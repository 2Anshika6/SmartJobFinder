import { useMemo, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { useCompanies, useCreateJob, useDismissJob, useFetchJobUrlPreview, useJobs, useMatches, useRecomputeMatches, useResume } from '../api/hooks'
import { useAuth } from '../context/auth'
import { Badge, Button, Card, ErrorNote, Spinner } from '../components/ui'
import { Icon } from '../components/Icon'
import type { JobSummary, MatchView } from '../api/types'

import { recommendationLabels, workModes } from '../lib/labels'

const companyColors = ['lilac', 'blue', 'green', 'peach']

export function JobsPage() {
  const canManageCatalog = useAuth().profile?.operator
  const [roleFilter, setRoleFilter] = useState(true)
  const [search, setSearch] = useState('')
  const [locationFilter, setLocationFilter] = useState('')
  const [sort, setSort] = useState('fit')
  const [showAddJob, setShowAddJob] = useState(false)
  const jobs = useJobs({ roleFilter })
  const matches = useMatches()
  const resume = useResume()
  const recompute = useRecomputeMatches()

  const matchByJobId = useMemo(
    () => new Map(matches.data?.map((match) => [match.jobId, match])),
    [matches.data],
  )

  const locations = useMemo(
    () => Array.from(new Set((jobs.data ?? []).map((job) => job.location).filter((value): value is string => !!value))).sort(),
    [jobs.data],
  )

  const terms = search.trim().toLowerCase().split(/\s+/).filter(Boolean)
  const results = (jobs.data ?? []).filter((job) => {
    const text = [job.title, job.companyName, job.location, job.remoteType && workModes[job.remoteType]].join(' ').toLowerCase()
    if (!terms.every((term) => text.includes(term))) return false
    if (locationFilter === 'REMOTE') return job.remoteType === 'REMOTE'
    if (locationFilter) return job.location === locationFilter
    return true
  }).sort((a, b) => {
    if (sort === 'recent') return Date.parse(b.postedAt ?? b.lastSeenAt) - Date.parse(a.postedAt ?? a.lastSeenAt)
    return (matchByJobId.get(b.id)?.fitScore ?? -1) - (matchByJobId.get(a.id)?.fitScore ?? -1)
  })

  return (
    <div className="jobs-page">
      <section className="jobs-hero" aria-labelledby="jobs-title">
        <div className="hero-copy">
          <h1 id="jobs-title">Find your next role</h1>
          <p>Explore open jobs and see how your skills match before you apply.</p>
        </div>
        <div className="hero-art" aria-hidden="true">
          <div className="orbit orbit-outer" /><div className="orbit orbit-inner" />
          <div className="hero-spark home-spark"><Icon name="brand" size={66} /></div>
          <div className="hero-spark small-spark"><Icon name="brand" size={21} /></div>
          <span className="orbit-dot" />
        </div>
      </section>

      <div className="jobs-columns">
        <section className="jobs-feed" aria-labelledby="open-jobs-title">
          <div className="section-heading">
            <h2 id="open-jobs-title">Open jobs</h2>
            <Button variant="secondary" onClick={() => recompute.mutate()} disabled={recompute.isPending}>
              {recompute.isPending ? <Spinner /> : 'Refresh fit scores'}
            </Button>
            {canManageCatalog && (
              <Button variant="secondary" aria-expanded={showAddJob} onClick={() => setShowAddJob((value) => !value)}>
                {!showAddJob && <Icon name="plus" size={16} />}
                {showAddJob ? 'Close form' : 'Add job from link'}
              </Button>
            )}
          </div>
          {canManageCatalog && showAddJob && <AddJobFromUrl onDone={() => setShowAddJob(false)} />}
          {recompute.isError && <ErrorNote message="Couldn't refresh fit scores. Please try again." />}

          <div className="job-filters">
            <label className="job-search">
              <Icon name="search" size={19} />
              <span className="sr-only">Search jobs</span>
              <input type="search" placeholder="Search by title, company, or location" value={search}
                onChange={(event) => setSearch(event.target.value)} />
            </label>
            <div className="job-filter-options">
              <label>
                <span className="sr-only">Job category</span>
                <select value={roleFilter ? 'engineering' : 'all'} onChange={(event) => setRoleFilter(event.target.value === 'engineering')}>
                  <option value="engineering">Engineering only</option>
                  <option value="all">All roles</option>
                </select>
              </label>
              <label>
                <span className="sr-only">Location</span>
                <select value={locationFilter} onChange={(event) => setLocationFilter(event.target.value)}>
                  <option value="">All locations</option>
                  <option value="REMOTE">Remote only</option>
                  {locations.map((location) => <option key={location} value={location}>{location}</option>)}
                </select>
              </label>
              <label>
                <span className="sr-only">Sort jobs</span>
                <select value={sort} onChange={(event) => setSort(event.target.value)}>
                  <option value="fit">Best fit first</option>
                  <option value="recent">Most recent</option>
                </select>
              </label>
            </div>
          </div>
          {matches.isError && <ErrorNote message="Fit scores couldn’t load. You can still browse open jobs." />}
          {jobs.isError && <ErrorNote message="Jobs couldn’t load. Please try again." />}
          {jobs.isError && <Button variant="secondary" onClick={() => void jobs.refetch()} disabled={jobs.isFetching}>Try again</Button>}
          {jobs.isLoading && <div className="loading-line"><Spinner /> Loading jobs…</div>}

          {jobs.data && (
            <>
              <p className="result-count" role="status">{results.length} {results.length === 1 ? 'job' : 'jobs'} found</p>
              {results.length ? (
                <ul className="job-list">
                  {results.map((job) => <JobListItem key={job.id} job={job} match={matchByJobId.get(job.id)} />)}
                </ul>
              ) : (
                <Card className="empty-state">
                  <div className="feature-icon"><Icon name="search" /></div>
                  <h3>{terms.length || locationFilter ? 'No jobs match your filters' : roleFilter ? 'No engineering jobs right now' : 'No open jobs right now'}</h3>
                  <p>{terms.length || locationFilter ? 'Try a different title, company, or location.' : roleFilter ? 'Check all roles for other openings.' : 'Check back when new jobs are added.'}</p>
                  {(terms.length > 0 || locationFilter) && <Button variant="secondary" onClick={() => { setSearch(''); setLocationFilter('') }}>Clear filters</Button>}
                  {!terms.length && !locationFilter && roleFilter && <Button variant="secondary" onClick={() => setRoleFilter(false)}>Browse all roles</Button>}
                  {!terms.length && !locationFilter && !roleFilter && canManageCatalog && <Link to="/companies" className="text-link">Manage job sources <Icon name="arrow" size={16} /></Link>}
                </Card>
              )}
            </>
          )}
        </section>

        <aside className="jobs-guide" aria-label="Resume and fit guidance">
          <Card className="guide-card">
            <div className="feature-icon"><Icon name="profile" size={23} /></div>
            <h2>{resume.data ? 'Your resume' : 'Add your resume'}</h2>
            <p>{resume.data ? 'Review the skills from your resume that JobFit uses for matching.' : 'Upload your resume and confirm your skills to help JobFit assess your fit for open roles.'}</p>
            <Link to="/profile" className="text-link">{resume.data ? 'Review your skills' : 'Go to resume & profile'} <Icon name="arrow" size={16} /></Link>
          </Card>
          <Card className="guide-card fit-guide">
            <div className="feature-icon feature-icon-green"><Icon name="skills" size={22} /></div>
            <h2>What is a fit score?</h2>
            <p>It’s a score out of 100 based on how your profile lines up with a role. Open a job to see which skills you match and which are missing.</p>
          </Card>
        </aside>
      </div>
    </div>
  )
}

function JobListItem({ job, match }: { job: JobSummary; match?: MatchView }) {
  const initials = job.companyName.trim().split(/\s+/).filter(Boolean).slice(0, 2)
    .map((word) => Array.from(word)[0]).join('').toUpperCase()
  const dismiss = useDismissJob()
  return (
    <li className="job-row-wrap">
      <Link to={`/jobs/${job.id}`} className="job-row">
        <span className={`company-mark company-${companyColors[job.companyId % companyColors.length]}`} aria-hidden="true">
          {initials || <Icon name="companies" />}
        </span>
        <div className="job-summary">
          <h3>{job.title}</h3>
          <p>{job.companyName}</p>
          {(job.location || job.remoteType) && (
            <div className="job-meta">
              {job.location && <span><Icon name="pin" size={15} />{job.location}</span>}
              {job.remoteType && <span className="work-mode">{workModes[job.remoteType]}</span>}
            </div>
          )}
        </div>
        <div className="job-fit">
          {match ? (
            <>
              <Badge tone={match.recommendation}>{recommendationLabels[match.recommendation]}</Badge>
              <span className="fit-score"><strong>{Math.round(match.fitScore)}</strong><span> / 100 fit</span></span>
            </>
          ) : <span className="unscored">No fit score</span>}
        </div>
        <span className="job-arrow"><Icon name="arrow" size={18} /></span>
      </Link>
      <button type="button" className="job-dismiss" aria-label={`Not interested in ${job.title} at ${job.companyName}`}
        disabled={dismiss.isPending}
        onClick={(event) => { event.preventDefault(); event.stopPropagation(); dismiss.mutate(job.id) }}>
        <Icon name="close" size={15} />
      </button>
    </li>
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
    fetchPreview.mutate(url, {
      onSuccess: (preview) => {
        setTitle(preview.title)
        setJdRaw(preview.jdRaw)
      },
    })
  }

  const onCreate = async (e: React.FormEvent) => {
    e.preventDefault()
    createJob.mutate({
      companyId: Number(companyId),
      title,
      jdRaw,
      applyUrl: url,
    }, {
      onSuccess: (job) => {
        onDone()
        navigate(`/jobs/${job.summary.id}`)
      },
    })
  }

  return (
    <Card>
      <h2 className="mb-1 text-base font-semibold">Add a job from a link</h2>
      <p className="mb-3 text-xs text-slate-500">
        Load the posting, then review the title and description before adding the job.
      </p>

      <form onSubmit={onFetch} className="mb-3 flex flex-wrap items-end gap-2">
        <label className="flex min-w-0 flex-1 flex-col gap-1 text-sm">
          Job posting URL
          <input
            required
            type="url"
            value={url}
            disabled={fetchPreview.isPending || createJob.isPending}
            onChange={(e) => {
              setUrl(e.target.value)
              fetchPreview.reset()
            }}
            placeholder="https://..."
            className="rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
          />
        </label>
        <Button type="submit" variant="secondary" disabled={fetchPreview.isPending || createJob.isPending}>
          {fetchPreview.isPending ? 'Loading…' : 'Load posting'}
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
            Job title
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
            {createJob.isPending ? 'Adding job…' : 'Add job'}
          </Button>
          {createJob.isError && <div className="mt-2"><ErrorNote message={createJob.error.message} /></div>}
        </form>
      )}
    </Card>
  )
}
