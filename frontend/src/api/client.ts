/** Thin fetch wrapper. All API calls go through here so error handling (RFC 7807 ProblemDetail bodies from
 *  the backend's ApiExceptionHandler) is consistent everywhere. */

export class ApiError extends Error {
  status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(`/api${path}`, init)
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
