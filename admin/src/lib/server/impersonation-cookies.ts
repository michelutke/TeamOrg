import type { Cookies } from '@sveltejs/kit';

// Kept free of imports from auth.ts so logout() can use it without an import cycle.
export const IMPERSONATION_COOKIE = 'admin_impersonation';
export const ORIGINAL_TOKEN_COOKIE = 'to_session_original';

/** Drops impersonation cookies without touching the session cookie. */
export function clearImpersonationCookies(cookies: Cookies): void {
	cookies.delete(IMPERSONATION_COOKIE, { path: '/' });
	cookies.delete(ORIGINAL_TOKEN_COOKIE, { path: '/' });
}
