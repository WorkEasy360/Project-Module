import { afterEach, describe, expect, it, vi } from 'vitest'
import { loadSession } from './session'
import { getSessionState } from '../context/sessionStore'
import { resetSessionForTest } from '../test/session'

const originalFetch = globalThis.fetch

describe('loadSession: the role of a Workeasy360 sign-in', () => {
  afterEach(() => {
    globalThis.fetch = originalFetch
    resetSessionForTest()
  })

  it.each([
    ['ADMIN', 'ADMIN'],
    ['MEMBER', 'MEMBER'],
    ['OWNER', 'MEMBER'],
    ['admin', 'MEMBER'],
    [undefined, 'MEMBER'],
  ])('the server says %j: the app treats it as %s (anything but ADMIN is the least privileged role)', async (role, expected) => {
    const body = { authenticated: true, user: { id: 'u1' }, organization: { id: 'o1' }, workspaceRole: role }
    globalThis.fetch = vi.fn().mockResolvedValue(
      new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } }),
    ) as unknown as typeof fetch

    await loadSession()

    expect(getSessionState()).toMatchObject({ status: 'authenticated', workspaceRole: expected })
  })
})
