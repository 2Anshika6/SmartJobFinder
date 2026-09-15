import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { useJobs, useMatches } from '../api/hooks'
import { useCurrentUser } from '../context/UserContext'
import { Badge, Card, Spinner } from '../components/ui'
import type { MatchView } from '../api/types'

export function JobsPage() {
  const { userId } = useCurrentUser()
  const [roleFilter, setRoleFilter] = useState(true)
  const jobs = useJobs({ roleFilter })
  const matches = useMatches(userId)

  const matchByJobId = useMemo(() => {
    const map = new Map<number, MatchView>()
    matches.data?.forEach((m) => map.set(m.jobId, m))
    return map
  }, [matches.data])

  const sorted = useMemo(() => {
    const list = jobs.data ?? []
    if (!userId) return list
    return [...list].sort((a, b) => (matchByJobId.get(b.id)?.fitScore ?? -1) - (matchByJobId.get(a.id)?.fitScore ?? -1))
  }, [jobs.data, matchByJobId, userId])

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <h1 className="text-xl font-semibold">Jobs</h1>
        <label className="flex items-center gap-2 text-sm text-slate-600 dark:text-slate-300">
          <input type="checkbox" checked={roleFilter} onChange={(e) => setRoleFilter(e.target.checked)} />
          Engineering roles only
        </label>
      </div>

      {jobs.isLoading && <Spinner />}
      {!userId && (
        <p className="text-sm text-amber-600 dark:text-amber-400">
          <Link to="/profile" className="underline">
            Select a profile
          </Link>{' '}
          to see fit scores and sort by them.
        </p>
      )}

      <div className="grid gap-3">
        {sorted.map((job) => {
          const match = matchByJobId.get(job.id)
          return (
            <Link key={job.id} to={`/jobs/${job.id}`}>
              <Card className="flex items-center justify-between transition-shadow hover:shadow-md">
                <div>
                  <div className="font-medium">{job.title}</div>
                  <div className="text-sm text-slate-500">
                    {job.companyName}
                    {job.location ? ` · ${job.location}` : ''}
                    {job.remoteType ? ` · ${job.remoteType}` : ''}
                  </div>
                </div>
                <div className="flex items-center gap-3">
                  {match && (
                    <>
                      <Badge tone={match.recommendation}>{match.recommendation.replace('_', ' ')}</Badge>
                      <span className="w-10 text-right text-sm font-semibold">{Math.round(match.fitScore)}</span>
                    </>
                  )}
                </div>
              </Card>
            </Link>
          )
        })}
        {jobs.data && jobs.data.length === 0 && (
          <p className="text-sm text-slate-500">
            No open jobs yet —{' '}
            <Link to="/companies" className="underline">
              import companies and scrape career sources
            </Link>{' '}
            first.
          </p>
        )}
      </div>
    </div>
  )
}
