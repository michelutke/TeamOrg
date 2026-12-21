package ch.teamorg.ui.inbox

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import ch.teamorg.domain.NotificationSettings
import ch.teamorg.domain.Team
import ch.teamorg.domain.TeamRoleEntry
import ch.teamorg.domain.UserRoles
import ch.teamorg.fake.FakeClubRepository
import ch.teamorg.fake.FakeNotificationRepository
import ch.teamorg.fake.FakeTeamRepository
import ch.teamorg.ui.MainDispatcherRule
import ch.teamorg.ui.TestActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationSettingsScreenTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val composeTestRule = createAndroidComposeRule<TestActivity>()

    private val notificationRepo = FakeNotificationRepository()
    private val teamRepo = FakeTeamRepository()
    private val clubRepo = FakeClubRepository()

    private fun givenCoachOf(teamId: String) {
        teamRepo.getMyRolesResult = Result.success(
            UserRoles(teamRoles = listOf(TeamRoleEntry(teamId, "c1", "coach")))
        )
        clubRepo.getClubTeamsResult = Result.success(listOf(Team(id = teamId, clubId = "c1", name = "Review team")))
        notificationRepo.settingsByTeam[teamId] = Result.success(NotificationSettings(userId = "u1", teamId = teamId))
    }

    private fun givenNoTeams() {
        teamRepo.getMyRolesResult = Result.success(UserRoles())
    }

    private fun makeViewModel() = NotificationSettingsViewModel(notificationRepo, teamRepo, clubRepo)

    private fun launchScreen(viewModel: NotificationSettingsViewModel = makeViewModel()) {
        composeTestRule.setContent {
            NotificationSettingsScreen(viewModel = viewModel, onBack = {})
        }
    }

    @Test
    fun open_withCoachTeam_showsChipAndCoachMode() {
        givenCoachOf("t1")

        launchScreen()

        composeTestRule.onNodeWithTag("chip_team_t1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("switch_events_new").assertIsDisplayed()
        composeTestRule.onNodeWithTag("radio_coach_per_response").assertIsDisplayed()
    }

    @Test
    fun open_noTeam_showsEmptyState() {
        givenNoTeams()

        launchScreen()

        composeTestRule.onNodeWithTag("txt_settings_no_team").assertIsDisplayed()
    }

    @Test
    fun open_rolesFailure_showsErrorAndRetryLoads() {
        teamRepo.getMyRolesResult = Result.failure(RuntimeException("You're offline. Team data not available."))
        launchScreen()
        composeTestRule.onNodeWithTag("txt_settings_error").assertIsDisplayed()

        givenCoachOf("t1")
        composeTestRule.onNodeWithTag("btn_settings_retry").performClick()

        composeTestRule.onNodeWithTag("chip_team_t1").assertIsDisplayed()
    }

    @Test
    fun reopen_sameViewModel_afterJoiningTeam_showsChip() {
        givenNoTeams()
        val viewModel = makeViewModel()
        var visible by mutableStateOf(true)
        composeTestRule.setContent {
            if (visible) NotificationSettingsScreen(viewModel = viewModel, onBack = {})
        }
        composeTestRule.onNodeWithTag("txt_settings_no_team").assertIsDisplayed()

        visible = false
        composeTestRule.waitForIdle()
        givenCoachOf("t1")
        visible = true

        composeTestRule.onNodeWithTag("chip_team_t1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("switch_events_new").assertIsDisplayed()
    }
}
