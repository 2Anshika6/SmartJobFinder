import { useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { useRegister } from '../api/hooks'
import { useAuth } from '../context/auth'
import { Button, Card, ErrorNote, Spinner } from '../components/ui'
import { GoogleSignInButton } from '../components/GoogleSignInButton'

export function RegisterPage() {
  const navigate = useNavigate()
  const { setSession } = useAuth()
  const register = useRegister()
  const [name, setName] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')

  const onSubmit = (e: React.FormEvent) => {
    e.preventDefault()
    register.mutate({ name, email, password }, { onSuccess: (result) => {
      setSession(result.token, result.profile)
      navigate('/jobs')
    } })
  }

  return (
    <div className="flex min-h-screen items-center justify-center px-4">
      <Card className="w-full max-w-sm">
        <h1 className="mb-1 text-xl font-semibold">JobFit</h1>
        <p className="mb-4 text-sm text-slate-500">Create an account.</p>
        <form onSubmit={onSubmit} className="space-y-3">
          <label className="flex flex-col gap-1 text-sm">
            Name
            <input
              required
              value={name}
              onChange={(e) => setName(e.target.value)}
              className="rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
            />
          </label>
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
            Password <span className="text-slate-400">(at least 8 characters)</span>
            <input
              required
              minLength={8}
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              className="rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
            />
          </label>
          <Button type="submit" disabled={register.isPending} className="w-full">
            {register.isPending ? <Spinner /> : 'Create account'}
          </Button>
        </form>
        {register.isError && <div className="mt-3"><ErrorNote message={register.error.message} /></div>}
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
          Already have an account?{' '}
          <Link to="/login" className="underline">
            Log in
          </Link>
        </p>
      </Card>
    </div>
  )
}
