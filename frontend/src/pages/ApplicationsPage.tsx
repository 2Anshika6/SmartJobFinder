import { useState } from 'react'
import { Link } from 'react-router-dom'
import { useApplications, useUpsertApplication } from '../api/hooks'
import { Badge, Button, Card, ErrorNote, PageHeading, Spinner } from '../components/ui'
import { Icon } from '../components/Icon'
import type { ApplicationStatus } from '../api/types'

import { applicationLabels } from '../lib/labels'

const statuses = Object.keys(applicationLabels) as ApplicationStatus[]
const statusTones: Partial<Record<ApplicationStatus, string>> = {
  APPLIED: 'RUNNING',
  INTERVIEWING: 'MEDIUM',
  OFFER: 'APPROVED',
  REJECTED: 'REJECTED',
}

export function ApplicationsPage() {
  const applications = useApplications()
  const upsert = useUpsertApplication()
  const [filter, setFilter] = useState<ApplicationStatus | ''>('')
  const all = applications.data ?? []
  const visible = filter ? all.filter((application) => application.status === filter) : all

  return (
    <div className="space-y-5">
      <PageHeading title="Applications" description="Keep track of saved jobs and update your progress as you apply." />
      {applications.isLoading && <div className="loading-line"><Spinner /> Loading applications…</div>}
      {applications.isError && <ErrorNote message="Applications couldn’t load. Please try again." />}
      {applications.isError && <Button variant="secondary" onClick={() => void applications.refetch()}>Try again</Button>}
      {upsert.isError && <ErrorNote message={upsert.error.message} />}
      {applications.data && all.length === 0 && (
        <Card className="empty-state">
          <div className="feature-icon"><Icon name="applications" /></div>
          <h3>No tracked jobs yet</h3>
          <p>Open a job and choose an application status to add it here.</p>
          <Link to="/jobs" className="text-link">Find jobs <Icon name="arrow" size={16} /></Link>
        </Card>
      )}
      {all.length > 0 && (
        <>
          <div className="job-filter-options">
            <label className="flex flex-wrap items-center gap-2 text-sm">
              Filter by status
              <select value={filter} onChange={(event) => setFilter(event.target.value as ApplicationStatus | '')}>
                <option value="">All statuses ({all.length})</option>
                {statuses.map((status) => (
                  <option key={status} value={status}>{applicationLabels[status]} ({all.filter((item) => item.status === status).length})</option>
                ))}
              </select>
            </label>
          </div>
          {visible.length === 0 && <Card>No jobs with this status.</Card>}
          {visible.length > 0 && (
            <ul className="job-list">
              {visible.map((application) => (
                <li key={application.id}>
                  <Card className="flex flex-wrap items-center justify-between gap-3">
                    <div className="min-w-0 break-words">
                      <Link to={`/jobs/${application.jobId}`} className="text-link text-base">{application.jobTitle}</Link>
                      <p className="text-sm text-slate-500">{application.companyName}</p>
                    </div>
                    <div className="job-filter-options items-center">
                      <Badge tone={statusTones[application.status]}>{applicationLabels[application.status]}</Badge>
                      <select value={application.status} aria-label={`Update status for ${application.jobTitle}`}
                        disabled={upsert.isPending}
                        onChange={(event) => upsert.mutate({
                          jobId: application.jobId,
                          status: event.target.value as ApplicationStatus,
                        })}>
                        {statuses.map((status) => <option key={status} value={status}>{applicationLabels[status]}</option>)}
                      </select>
                    </div>
                  </Card>
                </li>
              ))}
            </ul>
          )}
        </>
      )}
    </div>
  )
}
