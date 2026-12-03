import { afterEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import { PeopleProvider, usePeople } from './PeopleContext'
import { setIdentity } from './identityStore'
import { resetSessionForTest, signInAs } from '../test/session'
import { workspaceApi } from '../api/workspace'
import type { Account } from '../api/auth'

vi.mock('../api/workspace', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api/workspace')>()),
  workspaceApi: { people: vi.fn() },
}))

const ME = '11111111-2222-4333-8444-555555555555'
const ORG = '99999999-2222-4333-8444-555555555555'

function me(role: 'ADMIN' | 'MEMBER'): Account[] {
  return [{ id: ME, organizationId: ORG, email: 'ada@example.com', name: 'Ada', workspaceRole: role }]
}

function Probe() {
  const { isAdmin, canManageAccounts } = usePeople()
  return <div data-testid="people">{`admin=${isAdmin} accounts=${canManageAccounts}`}</div>
}

function renderProbe() {
  return render(
    <PeopleProvider>
      <Probe />
    </PeopleProvider>,
  )
}

describe('PeopleContext: who is an admin here', () => {
  afterEach(() => {
    setIdentity(null)
    resetSessionForTest()
  })

  it.each([
    ['ADMIN' as const, 'admin=true accounts=false'],
    ['MEMBER' as const, 'admin=false accounts=false'],
    [undefined, 'admin=false accounts=false'],
  ])(
    'a Workeasy360 sign-in takes its role (%s) from the session, and never administers email accounts',
    async (workspaceRole, expected) => {
      // Even when the people list would say otherwise: a Workeasy360 sign-in's role is its organization's.
      vi.mocked(workspaceApi.people).mockResolvedValue(me('ADMIN'))
      signInAs(ME, { orgId: ORG, workspaceRole })
      renderProbe()
      await waitFor(() => expect(workspaceApi.people).toHaveBeenCalled())
      expect(screen.getByTestId('people')).toHaveTextContent(expected)
    },
  )

  it.each([
    ['ADMIN' as const, 'admin=true accounts=true'],
    ['MEMBER' as const, 'admin=false accounts=false'],
  ])('an email account takes its role (%s) from the people list', async (role, expected) => {
    vi.mocked(workspaceApi.people).mockResolvedValue(me(role))
    setIdentity({ userId: ME, orgId: ORG, token: 'tok' })
    renderProbe()
    await waitFor(() => expect(screen.getByTestId('people')).toHaveTextContent(expected))
  })
})
