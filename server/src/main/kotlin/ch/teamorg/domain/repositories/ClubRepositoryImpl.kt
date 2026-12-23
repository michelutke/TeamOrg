package ch.teamorg.domain.repositories

import ch.teamorg.db.tables.ClubRolesTable
import ch.teamorg.db.tables.ClubsTable
import ch.teamorg.db.tables.TeamRolesTable
import ch.teamorg.db.tables.TeamSvLinksTable
import ch.teamorg.db.tables.TeamsTable
import ch.teamorg.db.tables.UsersTable
import ch.teamorg.domain.models.Club
import ch.teamorg.domain.models.ClubUser
import ch.teamorg.domain.models.Team
import ch.teamorg.domain.models.TeamAppearance
import ch.teamorg.domain.models.TeamRoleRef
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.*

class ClubRepositoryImpl : ClubRepository {
    override suspend fun create(name: String, sportType: String, location: String?, creatorUserId: UUID): Club = transaction {
        val clubId = ClubsTable.insert {
            it[ClubsTable.name] = name
            it[ClubsTable.sportType] = sportType
            it[ClubsTable.location] = location
        } get ClubsTable.id

        ClubRolesTable.insert {
            it[ClubRolesTable.clubId] = clubId
            it[ClubRolesTable.userId] = creatorUserId
            it[ClubRolesTable.role] = "club_manager"
        }

        ClubsTable.selectAll().where { ClubsTable.id eq clubId }
            .map(::rowToClub)
            .single()
    }

    override suspend fun findById(id: UUID): Club? = transaction {
        ClubsTable.selectAll().where { ClubsTable.id eq id }
            .map(::rowToClub)
            .singleOrNull()
    }

    override suspend fun update(id: UUID, name: String?, location: String?, logoUrl: String?): Club = transaction {
        ClubsTable.update({ ClubsTable.id eq id }) {
            if (name != null) it[ClubsTable.name] = name
            if (location != null) it[ClubsTable.location] = location
            if (logoUrl != null) it[ClubsTable.logoPath] = logoUrl
            it[ClubsTable.updatedAt] = java.time.Instant.now()
        }

        ClubsTable.selectAll().where { ClubsTable.id eq id }
            .map(::rowToClub)
            .single()
    }

    override suspend fun listTeams(clubId: UUID, includeArchived: Boolean): List<Team> = transaction {
        val memberCounts = TeamRolesTable
            .select(TeamRolesTable.teamId, TeamRolesTable.teamId.count())
            .groupBy(TeamRolesTable.teamId)
            .associate { it[TeamRolesTable.teamId] to it[TeamRolesTable.teamId.count()].toInt() }

        // Per-team SV link state: a team is "deprecated" iff it has >=1 link and none remain
        // active (all `deprecated_at` set), see §14.
        val teamsWithLinks = TeamSvLinksTable
            .select(TeamSvLinksTable.teamId)
            .withDistinct()
            .map { it[TeamSvLinksTable.teamId] }
            .toSet()
        val teamsWithActiveLink = TeamSvLinksTable
            .select(TeamSvLinksTable.teamId)
            .where { TeamSvLinksTable.deprecatedAt.isNull() }
            .withDistinct()
            .map { it[TeamSvLinksTable.teamId] }
            .toSet()

        // Non-archived teams only. Deprecated-but-not-yet-migrated teams are still unarchived
        // (archived_at is set only at migration time, §14), so they pass this filter and the
        // manager UI can surface the migrate-to flow; already-migrated sources stay hidden.
        TeamsTable.selectAll().where { TeamsTable.clubId eq clubId }
            .map { row ->
                val teamId = row[TeamsTable.id]
                val deprecated = teamId in teamsWithLinks && teamId !in teamsWithActiveLink
                rowToTeam(row, memberCounts[teamId] ?: 0, deprecated)
            }
            .filter { includeArchived || it.archivedAt == null }
    }

    override suspend fun listUsers(clubId: UUID, limit: Int, offset: Int): List<ClubUser> = transaction {
        val rows = (TeamsTable innerJoin TeamRolesTable innerJoin UsersTable)
            .select(
                UsersTable.id, UsersTable.displayName, UsersTable.email, UsersTable.avatarUrl,
                TeamsTable.id, TeamsTable.name, TeamRolesTable.role
            )
            .where { (TeamsTable.clubId eq clubId) and (UsersTable.provisional eq false) }
            .toList()
        rows.groupBy { it[UsersTable.id] }
            .map { (uid, rs) ->
                val first = rs.first()
                ClubUser(
                    userId = uid.toString(),
                    displayName = first[UsersTable.displayName],
                    email = first[UsersTable.email],
                    avatarUrl = first[UsersTable.avatarUrl],
                    teamRoles = rs.map {
                        TeamRoleRef(it[TeamsTable.id].toString(), it[TeamsTable.name], it[TeamRolesTable.role])
                    }
                )
            }
            .sortedBy { it.displayName.lowercase() }
            .drop(offset).take(limit)
    }

    override suspend fun hasRole(userId: UUID, clubId: UUID, role: String): Boolean = transaction {
        !ClubRolesTable.selectAll().where {
            (ClubRolesTable.userId eq userId) and
            (ClubRolesTable.clubId eq clubId) and
            (ClubRolesTable.role eq role)
        }.empty()
    }

    override suspend fun isMember(userId: UUID, clubId: UUID): Boolean = transaction {
        // 1. Direct club role (e.g. club_manager)
        val hasClubRole = !ClubRolesTable.selectAll().where {
            (ClubRolesTable.userId eq userId) and (ClubRolesTable.clubId eq clubId)
        }.empty()
        if (hasClubRole) return@transaction true

        // 2. Any team role within a team belonging to this club
        !(TeamRolesTable innerJoin TeamsTable).selectAll().where {
            (TeamRolesTable.userId eq userId) and (TeamsTable.clubId eq clubId)
        }.empty()
    }

    override suspend fun createSelfServe(name: String, sportType: String, location: String?, kind: String, ownerUserId: UUID): UUID = transaction {
        val clubId = ClubsTable.insert {
            it[ClubsTable.name] = name
            it[ClubsTable.sportType] = sportType
            it[ClubsTable.location] = location
            it[ClubsTable.status] = "pending"
            it[ClubsTable.kind] = kind
            it[ClubsTable.ownerUserId] = ownerUserId
            it[ClubsTable.billingMode] = "stripe"
            it[ClubsTable.billingStatus] = "active"
        } get ClubsTable.id

        ClubRolesTable.insert {
            it[ClubRolesTable.clubId] = clubId
            it[ClubRolesTable.userId] = ownerUserId
            it[ClubRolesTable.role] = "club_manager"
        }

        clubId
    }

    override suspend fun findOwnerId(clubId: UUID): UUID? = transaction {
        ClubsTable.selectAll().where { ClubsTable.id eq clubId }
            .map { it[ClubsTable.ownerUserId] }
            .singleOrNull()
    }

    override suspend fun findKind(clubId: UUID): String? = transaction {
        ClubsTable.selectAll().where { ClubsTable.id eq clubId }
            .map { it[ClubsTable.kind] }
            .singleOrNull()
    }

    override suspend fun setStatus(clubId: UUID, status: String): Unit = transaction {
        ClubsTable.update({ ClubsTable.id eq clubId }) {
            it[ClubsTable.status] = status
            it[ClubsTable.updatedAt] = java.time.Instant.now()
        }
    }

    override suspend fun setKind(clubId: UUID, kind: String): Unit = transaction {
        ClubsTable.update({ ClubsTable.id eq clubId }) {
            it[ClubsTable.kind] = kind
            it[ClubsTable.updatedAt] = java.time.Instant.now()
        }
    }

    override suspend fun countActiveTeams(clubId: UUID): Int = transaction {
        TeamsTable.selectAll().where { (TeamsTable.clubId eq clubId) and (TeamsTable.archivedAt.isNull()) }.count().toInt()
    }

    override suspend fun findWriteBlock(clubId: UUID): ClubWriteBlock? = transaction {
        val row = ClubsTable.selectAll().where { ClubsTable.id eq clubId }.singleOrNull()
        when {
            row == null -> null
            row[ClubsTable.billingStatus] == "frozen" -> ClubWriteBlock.FROZEN
            row[ClubsTable.status] == "pending" -> ClubWriteBlock.PENDING_SETUP
            else -> null
        }
    }

    private fun rowToClub(row: ResultRow) = Club(
        id = row[ClubsTable.id].toString(),
        name = row[ClubsTable.name],
        sportType = row[ClubsTable.sportType],
        location = row[ClubsTable.location],
        logoUrl = row[ClubsTable.logoPath],
        billingStatus = row[ClubsTable.billingStatus],
        billingMode = row[ClubsTable.billingMode],
        status = row[ClubsTable.status],
        createdAt = row[ClubsTable.createdAt].toString(),
        updatedAt = row[ClubsTable.updatedAt].toString()
    )

    private fun rowToTeam(row: ResultRow, memberCount: Int = 0, deprecated: Boolean = false): Team {
        val shape = row[TeamsTable.appearanceShape]
        val color = row[TeamsTable.appearanceColor]
        return Team(
            id = row[TeamsTable.id].toString(),
            clubId = row[TeamsTable.clubId].toString(),
            name = row[TeamsTable.name],
            memberCount = memberCount,
            description = row[TeamsTable.description],
            appearance = if (shape != null && color != null) TeamAppearance(shape, color) else null,
            archivedAt = row[TeamsTable.archivedAt]?.toString(),
            deprecated = deprecated,
            createdAt = row[TeamsTable.createdAt].toString(),
            updatedAt = row[TeamsTable.updatedAt].toString()
        )
    }
}
