import { useMemo, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { useCompanies, useCreateJob, useFetchJobUrlPreview, useJobs, useMatches } from '../api/hooks'
import { useAuth } from '../context/auth'
import { Badge, Button, Card, ErrorNote, Spinner } from '../components/ui'
import type { MatchView } from '../api/types'

export function JobsPage() {
  const canManageCatalog = useAuth().profile?.operator
  const [roleFilter, setRoleFilter] = useState(true)
  const jobs = useJobs({ roleFilter })
  const matches = useMatches()
  const [showAddJob, setShowAddJob] = useState(false)

  const matchByJobId = useMemo(() => {
    const map = new Map<number, MatchView>()
    matches.data?.forEach((m) => map.set(m.jobId, m))
    return map
  }, [matches.data])

  const sorted = useMemo(() => {
    const list = jobs.data ?? []
    return [...list].sort((a, b) => (matchByJobId.get(b.id)?.fitScore ?? -1) - (matchByJobId.get(a.id)?.fitScore ?? -1))
  }, [jobs.data, matchByJobId])

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <h1 className="text-xl font-semibold">Jobs</h1>
        <div className="flex items-center gap-4">
          <label className="flex items-center gap-2 text-sm text-slate-600 dark:text-slate-300">
            <input type="checkbox" checked={roleFilter} onChange={(e) => setRoleFilter(e.target.checked)} />
            Engineering roles only
          </label>
          {canManageCatalog && <Button variant="secondary" onClick={() => setShowAddJob((v) => !v)}>
            {showAddJob ? 'Cancel' : 'Add a job from a link'}
          </Button>}
        </div>
      </div>

      {canManageCatalog && showAddJob && <AddJobFromUrl onDone={() => setShowAddJob(false)} />}

      {jobs.isLoading && <Spinner />}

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

/** Paste a job posting URL, fetch its text, review/fix the title before it's created (jobs can't be edited
 *  afterward), then create it. A freshly-created job is extracted and scored immediately by the backend, so
 *  it's ready to look at as soon as this navigates to it. */
function AddJobFromUrl({ onDone }: { onDone: () => void }) {
  const companies = useCompanies()
  const fetchPreview = useFetchJobUrlPreview()
  const createJob = useCreateJob()
  const navigate = useNavigate()

  const [url, setUrl] = useState('')
  const [companyId, setCompanyId] = useState('')
  const [title, setTitle] = useState('')
  const [jdRaw, setJdRaw] = useState('')

  const onFetch = async (e: React.FormEvent) => {
    e.preventDefault()
    const preview = await fetchPreview.mutateAsync(url)
    setTitle(preview.title)
    setJdRaw(preview.jdRaw)
  }

  const onCreate = async (e: React.FormEvent) => {
    e.preventDefault()
    const job = await createJob.mutateAsync({
      companyId: Number(companyId),
      title,
      jdRaw,
      applyUrl: url,
    })
    onDone()
    navigate(`/jobs/${job.summary.id}`)
  }

  return (
    <Card>
      <h2 className="mb-1 text-base font-semibold">Add a job from a link</h2>
      <p className="mb-3 text-xs text-slate-500">
        Fetches the page's text so you don't have to copy-paste the description. Review the title below — jobs
        can't be edited once created.
      </p>

      <form onSubmit={onFetch} className="mb-3 flex items-end gap-2">
        <label className="flex flex-1 flex-col gap-1 text-sm">
          Job posting URL
          <input
            required
            type="url"
            value={url}
            onChange={(e) => setUrl(e.target.value)}
            placeholder="https://..."
            className="rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
          />
        </label>
        <Button type="submit" variant="secondary" disabled={fetchPreview.isPending}>
          {fetchPreview.isPending ? <Spinner /> : 'Fetch'}
        </Button>
      </form>
      {fetchPreview.isError && <div className="mb-3"><ErrorNote message={fetchPreview.error.message} /></div>}

      {fetchPreview.isSuccess && (
        <form onSubmit={onCreate} className="space-y-3">
          <label className="flex flex-col gap-1 text-sm">
            Company
            <select
              required
              value={companyId}
              onChange={(e) => setCompanyId(e.target.value)}
              className="rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
            >
              <option value="" disabled>
                Select a company
              </option>
              {companies.data?.map((c) => (
                <option key={c.id} value={c.id}>
                  {c.name}
                </option>
              ))}
            </select>
          </label>
          <label className="flex flex-col gap-1 text-sm">
            Title <span className="text-slate-400">(check this — guessed from the page)</span>
            <input
              required
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              className="rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
            />
          </label>
          <label className="flex flex-col gap-1 text-sm">
            Job description
            <textarea
              required
              value={jdRaw}
              onChange={(e) => setJdRaw(e.target.value)}
              rows={8}
              className="rounded-md border border-slate-300 px-2 py-1 font-mono text-xs dark:border-slate-700 dark:bg-slate-800"
            />
          </label>
          <Button type="submit" disabled={createJob.isPending}>
            {createJob.isPending ? <Spinner /> : 'Create job'}
          </Button>
          {createJob.isError && <div className="mt-2"><ErrorNote message={createJob.error.message} /></div>}
        </form>
      )}
    </Card>
  )
}
