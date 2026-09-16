import { createContext, useContext, useMemo, useState, type ReactNode } from 'react'
import { setToken as persistToken } from '../api/client'
import type { UserProfile } from '../api/types'

const PROFILE_KEY = 'jobfit.profile'

interface AuthContextValue {
  profile: UserProfile | null
  userId: number | undefined
  isAuthenticated: boolean
  /** Called after a successful register/login response — stores the token client.ts attaches to every
   *  request, plus the profile it belongs to. */
  setSession: (token: string, profile: UserProfile) => void
  logout: () => void
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined)

function loadStoredProfile(): UserProfile | null {
  const stored = localStorage.getItem(PROFILE_KEY)
  if (!stored) return null
  try {
    return JSON.parse(stored) as UserProfile
  } catch {
    return null
  }
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [profile, setProfile] = useState<UserProfile | null>(loadStoredProfile)

  const value = useMemo<AuthContextValue>(
    () => ({
      profile,
      userId: profile?.id,
      isAuthenticated: profile !== null,
      setSession: (token, newProfile) => {
        persistToken(token)
        localStorage.setItem(PROFILE_KEY, JSON.stringify(newProfile))
        setProfile(newProfile)
      },
      logout: () => {
        persistToken(null)
        localStorage.removeItem(PROFILE_KEY)
        setProfile(null)
      },
    }),
    [profile],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext)
  if (!ctx) throw new Error('useAuth must be used within an AuthProvider')
  return ctx
}

/** Compatibility shim: every page that only ever needed "the active user's id" (JobDetailPage, JobsPage,
 *  SkillGapPage, Layout) keeps working unchanged — it now comes from the logged-in account instead of a
 *  manually-picked profile. */
export function useCurrentUser(): { userId: number | undefined } {
  const { userId } = useAuth()
  return { userId }
}
