import { createContext, useContext, useMemo, useState, type ReactNode } from 'react'

const STORAGE_KEY = 'jobfit.currentUserId'

interface UserContextValue {
  userId: number | undefined
  setUserId: (id: number | undefined) => void
}

const UserContext = createContext<UserContextValue | undefined>(undefined)

/** Single-user personal tool (D6) — no auth. Just "which profile row is active", held once here so every
 *  screen sees the same value the instant it changes (a plain localStorage read per-component would miss
 *  same-tab updates — the browser's `storage` event only fires in *other* tabs). */
export function UserProvider({ children }: { children: ReactNode }) {
  const [userId, setUserIdState] = useState<number | undefined>(() => {
    const stored = localStorage.getItem(STORAGE_KEY)
    return stored ? Number(stored) : undefined
  })

  const value = useMemo<UserContextValue>(
    () => ({
      userId,
      setUserId: (id) => {
        setUserIdState(id)
        if (id === undefined) localStorage.removeItem(STORAGE_KEY)
        else localStorage.setItem(STORAGE_KEY, String(id))
      },
    }),
    [userId],
  )

  return <UserContext.Provider value={value}>{children}</UserContext.Provider>
}

export function useCurrentUser(): UserContextValue {
  const ctx = useContext(UserContext)
  if (!ctx) throw new Error('useCurrentUser must be used within a UserProvider')
  return ctx
}
