import { describe, expect, it, vi } from 'vitest';
import type { Cookies } from '@sveltejs/kit';
import { logout } from './auth';

vi.mock('$app/environment', () => ({ dev: true }));

describe('logout', () => {
	it('test_logout_duringImpersonation_clearsImpersonationCookies', () => {
		const deleted: string[] = [];
		const cookies = { delete: (name: string) => deleted.push(name) } as unknown as Cookies;

		logout(cookies);

		expect(deleted).toEqual(
			expect.arrayContaining([
				'to_session',
				'admin_session',
				'admin_impersonation',
				'to_session_original'
			])
		);
	});
});
