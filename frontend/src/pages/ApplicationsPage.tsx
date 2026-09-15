import { Link } from 'react-router-dom'
import { useApplications, useUpsertApplication } from '../api/hooks'
import { Card, Spinner } from '../components/ui'
import type { ApplicationStatus } from '../api/types'

const COLUMNS: ApplicationStatus[] = ['SAVED', 'APPLIED', 'INTERVIEWING', 'OFFER', 'REJECTED', 'WITHDRAWN']

export function ApplicationsPage() {
  const applications = useApplications()
  const upsert = useUpsertApplication()

  if (applications.isLoading) return <Spinner />

  return (
    <div className="space-y-4">
      <h1 className="text-xl font-semibold">Applications</h1>
      <div className="grid grid-cols-1 gap-3 overflow-x-auto sm:grid-cols-3 lg:grid-cols-6">
        {COLUMNS.map((status) => {
          const items = applications.data?.filter((a) => a.status === status) ?? []
          return (
            <div key={status} className="min-w-[200px]">
              <div className="mb-2 text-xs font-semibold uppercase text-slate-500">
                {status} ({items.length})
              </div>
              <div className="space-y-2">
                {items.map((app) => (
                  <Card key={app.id} className="p-3">
                    <Link to={`/jobs/${app.jobId}`} className="text-sm font-medium hover:underline">
                      {app.jobTitle}
                    </Link>
                    <div className="text-xs text-slate-500">{app.companyName}</div>
                    <select
                      value={app.status}
                      onChange={(e) => upsert.mutate({ jobId: app.jobId, status: e.target.value as ApplicationStatus })}
                      className="mt-2 w-full rounded border border-slate-300 px-1 py-0.5 text-xs dark:border-slate-700 dark:bg-slate-800"
                    >
                      {COLUMNS.map((s) => (
                        <option key={s} value={s}>
                          {s}
                        </option>
                      ))}
                    </select>
                  </Card>
                ))}
              </div>
            </div>
          )
        })}
      </div>
      {applications.data?.length === 0 && (
        <p className="text-sm text-slate-500">
          Nothing tracked yet — set a status on a job's detail page to add it here.
        </p>
      )}
    </div>
  )
}
