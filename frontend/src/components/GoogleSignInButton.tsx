import { useEffect, useRef } from 'react'
import { useGoogleSignIn } from '../api/hooks'
import type { UserProfile } from '../api/types'
import { ErrorNote } from './ui'

declare global {
  interface Window {
    google?: {
      accounts: {
        id: {
          initialize: (config: { client_id: string; callback: (response: { credential: string }) => void }) => void
          renderButton: (parent: HTMLElement, options: Record<string, unknown>) => void
        }
      }
    }
  }
}

const CLIENT_ID = import.meta.env.VITE_GOOGLE_CLIENT_ID as string | undefined
const SCRIPT_SRC = 'https://accounts.google.com/gsi/client'

function loadGsiScript(): Promise<void> {
  if (window.google?.accounts?.id) return Promise.resolve()
  const existing = document.querySelector<HTMLScriptElement>(`script[src="${SCRIPT_SRC}"]`)
  if (existing) {
    return new Promise((resolve) => existing.addEventListener('load', () => resolve(), { once: true }))
  }
  return new Promise((resolve) => {
    const script = document.createElement('script')
    script.src = SCRIPT_SRC
    script.async = true
    script.defer = true
    script.onload = () => resolve()
    document.head.appendChild(script)
  })
}

/** Renders Google's own "Sign in with Google" button (its look is controlled by Google, not us — that's
 *  required by their branding guidelines) and exchanges the resulting ID token for our own JWT. Renders
 *  nothing if VITE_GOOGLE_CLIENT_ID is unset, so the password-only flow keeps working without it. */
export function GoogleSignInButton({ onSignedIn }: { onSignedIn: (token: string, profile: UserProfile) => void }) {
  const container = useRef<HTMLDivElement>(null)
  const googleSignIn = useGoogleSignIn()

  useEffect(() => {
    if (!CLIENT_ID || !container.current) return
    let cancelled = false
    loadGsiScript().then(() => {
      if (cancelled || !window.google || !container.current) return
      window.google.accounts.id.initialize({
        client_id: CLIENT_ID,
        callback: (response) => {
          googleSignIn.mutate(response.credential, {
            onSuccess: (result) => onSignedIn(result.token, result.profile),
          })
        },
      })
      window.google.accounts.id.renderButton(container.current, {
        theme: 'outline',
        size: 'large',
        width: 320,
      })
    })
    return () => {
      cancelled = true
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  if (!CLIENT_ID) return null

  return (
    <div className="flex flex-col items-center gap-2">
      <div ref={container} />
      {googleSignIn.isError && <ErrorNote message={googleSignIn.error.message} />}
    </div>
  )
}
