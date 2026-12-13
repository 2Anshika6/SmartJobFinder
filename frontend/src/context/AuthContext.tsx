import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { getToken, SESSION_EXPIRED_EVENT, setToken as persistToken } from '../api/client'
import type { UserProfile } from '../api/types'
import { AuthContext, type AuthContextValue } from './auth'

const PROFILE_KEY = 'jobfit.profile'

function loadStoredProfile(): UserProfile | null {
  if (!getToken()) return null
  const stored = localStorage.getItem(PROFILE_KEY)
  if (!stored) return null
  try {
    return JSON.parse(stored) as UserProfile
  } catch {
    return null
  }
}

function createQueryClient() {
  return new QueryClient({ defaultOptions: { queries: { staleTime: 10_000, retry: 1 } } })
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [profile, setProfile] = useState<UserProfile | null>(loadStoredProfile)
  const [queries, setQueries] = useState(() => ({ client: createQueryClient(), revision: 0 }))

  const resetQueries = useCallback(() => {
    void queries.client.cancelQueries()
    queries.client.clear()
    const client = createQueryClient()
    setQueries(({ revision }) => ({ client, revision: revision + 1 }))
  }, [queries.client])
  const logout = useCallback(() => {
    persistToken(null)
    localStorage.removeItem(PROFILE_KEY)
    setProfile(null)
    resetQueries()
  }, [resetQueries])

  useEffect(() => {
    window.addEventListener(SESSION_EXPIRED_EVENT, logout)
    return () => window.removeEventListener(SESSION_EXPIRED_EVENT, logout)
  }, [logout])

  const value = useMemo<AuthContextValue>(
    () => ({
      profile,
      userId: profile?.id,
      isAuthenticated: profile !== null,
      setSession: (token, newProfile) => {
        resetQueries()
        persistToken(token)
        localStorage.setItem(PROFILE_KEY, JSON.stringify(newProfile))
        setProfile(newProfile)
      },
      logout,
    }),
    [profile, logout, resetQueries],
  )

  return (
    <AuthContext.Provider value={value}>
      <QueryClientProvider key={queries.revision} client={queries.client}>{children}</QueryClientProvider>
    </AuthContext.Provider>
  )
}
