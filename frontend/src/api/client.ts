/** Thin fetch wrapper. All API calls go through here so error handling (RFC 7807 ProblemDetail bodies from
 *  the backend's ApiExceptionHandler) and auth (attaching the token, reacting to it expiring) stay consistent
 *  everywhere instead of being re-implemented per hook. */

const TOKEN_KEY = 'jobfit.token'

export function getToken(): string | null {
  return localStorage.getItem(TOKEN_KEY)
}

/** The only place the token is written — AuthContext calls this on login/register/logout, and this file reads
 *  it back on every request. A plain module function (not context state) because fetch calls here happen
 *  outside of React's render cycle. */
export function setToken(token: string | null): void {
  if (token) localStorage.setItem(TOKEN_KEY, token)
  else localStorage.removeItem(TOKEN_KEY)
}

export class ApiError extends Error {
  status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers)
  const token = getToken()
  if (token) headers.set('Authorization', `Bearer ${token}`)

  const response = await fetch(`/api${path}`, { ...init, headers })

  if (response.status === 401) {
    // The token is missing, expired, or was never valid — nothing recoverable client-side. Clear it and send
    // the user back to log in, rather than letting every caller handle this the same way independently.
    setToken(null)
    if (!window.location.pathname.startsWith('/login')) {
      window.location.assign('/login')
    }
    throw new ApiError(401, 'Session expired — please log in again.')
  }
  if (!response.ok) {
    let message = response.statusText
    try {
      const problem = (await response.json()) as { detail?: string; title?: string }
      message = problem.detail ?? problem.title ?? message
    } catch {
      // Body wasn't a ProblemDetail (or wasn't JSON at all) — fall back to the status text.
    }
    throw new ApiError(response.status, message)
  }
  if (response.status === 204) {
    return undefined as T
  }
  return (await response.json()) as T
}

function withJsonBody(method: string, body?: unknown): RequestInit {
  return {
    method,
    headers: { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  }
}

export const api = {
  get: <T>(path: string) => request<T>(path),
  post: <T>(path: string, body?: unknown) => request<T>(path, withJsonBody('POST', body)),
  put: <T>(path: string, body?: unknown) => request<T>(path, withJsonBody('PUT', body)),
  // No Content-Type here: the browser sets multipart/form-data with the correct boundary for a FormData body.
  postForm: <T>(path: string, form: FormData) => request<T>(path, { method: 'POST', body: form }),
}
