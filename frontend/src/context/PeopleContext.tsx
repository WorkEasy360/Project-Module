import { createContext, useContext, useMemo, type ReactNode } from 'react'
import type { Account } from '../api/auth'
import { workspaceApi } from '../api/workspace'
import { useAsyncData } from '../hooks/useAsyncData'
import { useIdentity } from './IdentityContext'

interface PeopleContextValue {
  people: Account[]
  /** A person's name. Someone with no account, from before sign-in existed, shows a short id. */
  nameOf: (userId: string) => string
  /** An admin of this workspace: an email account's role, or a Workeasy360 sign-in's role in its organization. */
  isAdmin: boolean
  /**
   * May invite people and create password reset links: an admin with an email account. A Workeasy360 sign-in's
   * teammates and passwords are managed in Workeasy360, so it never administers email accounts here.
   */
  canManageAccounts: boolean
  reload: () => void
}

const FALLBACK: PeopleContextValue = {
  people: [],
  nameOf: (userId) => userId.slice(0, 8),
  isAdmin: false,
  canManageAccounts: false,
  reload: () => undefined,
}

const PeopleContext = createContext<PeopleContextValue>(FALLBACK)

/** Loads the workspace's people once, so any screen can show a name instead of an id. */
export function PeopleProvider({ children }: { children: ReactNode }) {
  const { identity } = useIdentity()
  const { data, reload } = useAsyncData(() => workspaceApi.people(), [identity?.userId])

  const value = useMemo<PeopleContextValue>(() => {
    const people = data ?? []
    const byId = new Map(people.map((person) => [person.id, person]))
    const workeasy360 = identity?.provider === 'workeasy360'
    const isAdmin = identity
      ? workeasy360
        ? identity.workspaceRole === 'ADMIN'
        : byId.get(identity.userId)?.workspaceRole === 'ADMIN'
      : false
    return {
      people,
      // The signed-in person's own name is known even without an email account (a Workeasy360 sign-in).
      nameOf: (userId) =>
        byId.get(userId)?.name ?? (identity && userId === identity.userId && identity.name ? identity.name : FALLBACK.nameOf(userId)),
      isAdmin,
      // Inviting people and password reset links are for email accounts; a Workeasy360 sign-in's
      // teammates come from Workeasy360, so it never administers the email workspace.
      canManageAccounts: isAdmin && !workeasy360,
      reload,
    }
  }, [data, identity, reload])

  return <PeopleContext.Provider value={value}>{children}</PeopleContext.Provider>
}

export function usePeople(): PeopleContextValue {
  return useContext(PeopleContext)
}
