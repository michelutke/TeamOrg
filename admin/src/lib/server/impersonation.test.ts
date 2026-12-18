import { describe, expect, it } from 'vitest';
import { isGenuineImpersonation } from './impersonation-guard';

const ACTIVE_STATE = { active: true };

describe('isGenuineImpersonation', () => {
	it('test_isGenuineImpersonation_forgedCookieWithoutOriginalToken_inactive', async () => {
		const resolve = async () => ({ isSuperAdmin: true });
		expect(await isGenuineImpersonation(ACTIVE_STATE, undefined, resolve)).toBe(false);
	});

	it('test_isGenuineImpersonation_originalTokenNotSuperAdmin_inactive', async () => {
		const resolve = async () => ({ isSuperAdmin: false });
		expect(await isGenuineImpersonation(ACTIVE_STATE, 'token', resolve)).toBe(false);
	});

	it('test_isGenuineImpersonation_originalTokenUnresolvable_inactive', async () => {
		const resolve = async () => null;
		expect(await isGenuineImpersonation(ACTIVE_STATE, 'token', resolve)).toBe(false);
	});

	it('test_isGenuineImpersonation_originalTokenSuperAdmin_active', async () => {
		const resolve = async () => ({ isSuperAdmin: true });
		expect(await isGenuineImpersonation(ACTIVE_STATE, 'token', resolve)).toBe(true);
	});

	it('test_isGenuineImpersonation_stateInactive_inactive', async () => {
		const resolve = async () => ({ isSuperAdmin: true });
		expect(await isGenuineImpersonation({ active: false }, 'token', resolve)).toBe(false);
	});
});
