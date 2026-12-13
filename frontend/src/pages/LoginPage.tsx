import { useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { useLogin } from '../api/hooks'
import { useAuth } from '../context/auth'
import { Button, Card, ErrorNote, Spinner } from '../components/ui'
import { GoogleSignInButton } from '../components/GoogleSignInButton'

export function LoginPage() {
  const { setSession } = useAuth()
  const navigate = useNavigate()
  const login = useLogin()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')

  const onSubmit = (e: React.FormEvent) => {
    e.preventDefault()
    login.mutate({ email, password }, { onSuccess: (result) => {
      setSession(result.token, result.profile)
      navigate('/jobs')
    } })
  }

  return (
    <div className="flex min-h-screen items-center justify-center px-4">
      <Card className="w-full max-w-sm">
        <h1 className="mb-1 text-xl font-semibold">JobFit</h1>
        <p className="mb-4 text-sm text-slate-500">Log in to your account.</p>
        <form onSubmit={onSubmit} className="space-y-3">
          <label className="flex flex-col gap-1 text-sm">
            Email
            <input
              required
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              className="rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
            />
          </label>
          <label className="flex flex-col gap-1 text-sm">
            Password
            <input
              required
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              className="rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
            />
          </label>
          <Button type="submit" disabled={login.isPending} className="w-full">
            {login.isPending ? <Spinner /> : 'Log in'}
          </Button>
        </form>
        {login.isError && <div className="mt-3"><ErrorNote message={login.error.message} /></div>}
        <div className="my-4 flex items-center gap-2 text-xs text-slate-400">
          <div className="h-px flex-1 bg-slate-200 dark:bg-slate-700" />
          or
          <div className="h-px flex-1 bg-slate-200 dark:bg-slate-700" />
        </div>
        <GoogleSignInButton
          onSignedIn={(token, profile) => {
            setSession(token, profile)
            navigate('/jobs')
          }}
        />
        <p className="mt-4 text-center text-sm text-slate-500">
          No account?{' '}
          <Link to="/register" className="underline">
            Register
          </Link>
        </p>
      </Card>
    </div>
  )
}
