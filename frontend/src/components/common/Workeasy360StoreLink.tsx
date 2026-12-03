import { DEFAULT_STORE_URL, useSignInOptions } from '../../api/signInOptions'

/**
 * The way back to the WorkEasy360 Store, for "your organization has no Easy Project subscription"
 * (`not_entitled`) and "you have no seat" (`no_seat`): the Store is where a trial is started, Easy Project is
 * bought or seats are added. The address is the server's `WORKEASY360_STORE_URL`.
 */
export function Workeasy360StoreLink({ className }: { className?: string }) {
  const options = useSignInOptions()
  return (
    <a className={className} href={options?.storeUrl ?? DEFAULT_STORE_URL}>
      Go to the WorkEasy360 Store
    </a>
  )
}
