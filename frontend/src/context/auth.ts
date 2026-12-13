import { createContext, useContext } from 'react'
import type { UserProfile } from '../api/types'

export interface AuthContextValue {
  profile: UserProfile | null
  userId: number | undefined
  isAuthenticated: boolean
  setSession: (token: string, profile: UserProfile) => void
  logout: () => void
}

export const AuthContext = createContext<AuthContextValue | undefined>(undefined)

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext)
  if (!context) throw new Error('useAuth must be used within an AuthProvider')
  return context
}

export function useCurrentUser(): { userId: number | undefined } {
  return { userId: useAuth().userId }
}
