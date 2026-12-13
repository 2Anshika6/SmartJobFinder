import { usePipelineRuns } from '../api/hooks'
import { Badge, Card, ErrorNote, PageHeading, Spinner } from '../components/ui'

export function RunsPage() {
  const runs = usePipelineRuns()

  return (
    <div className="space-y-4">
      <PageHeading title="Import activity" description="See the progress of company imports, career page discovery, and job collection." />
      {runs.isError && <ErrorNote message="Import activity couldn’t load." />}
      <Card>
        {runs.isLoading && <Spinner />}
        <div className="divide-y divide-slate-200 dark:divide-slate-800">
          {runs.data?.map((run) => (
            <div key={run.id} className="py-3">
              <div className="flex items-center justify-between">
                <div className="font-medium">{run.kind}</div>
                <Badge tone={run.status}>{run.status}</Badge>
              </div>
              <div className="text-xs text-slate-500">
                Started {new Date(run.startedAt).toLocaleString()}
                {run.finishedAt && ` · finished ${new Date(run.finishedAt).toLocaleString()}`}
              </div>
              {Object.keys(run.stats).length > 0 && (
                <div className="mt-1 flex flex-wrap gap-x-4 gap-y-1 text-xs text-slate-600 dark:text-slate-400">
                  {Object.entries(run.stats).map(([k, v]) => (
                    <span key={k}>
                      {k}: <strong>{String(v)}</strong>
                    </span>
                  ))}
                </div>
              )}
              {run.error && <div className="mt-1 text-xs text-red-600 dark:text-red-400">{run.error}</div>}
            </div>
          ))}
          {runs.data?.length === 0 && <p className="text-sm text-slate-500">No runs yet.</p>}
        </div>
      </Card>
    </div>
  )
}
