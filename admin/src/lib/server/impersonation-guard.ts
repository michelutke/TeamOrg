/**
 * The `admin_impersonation` cookie is client-writable, so it is only trusted when the
 * httpOnly original-token cookie (set by startImpersonation) resolves to a super-admin.
 */
export async function isGenuineImpersonation(
	state: { active: boolean },
	originalToken: string | undefined,
	resolveToken: (token: string) => Promise<{ isSuperAdmin: boolean } | null>
): Promise<boolean> {
	if (!state.active || !originalToken) return false;
	const originalUser = await resolveToken(originalToken);
	return originalUser?.isSuperAdmin === true;
}
