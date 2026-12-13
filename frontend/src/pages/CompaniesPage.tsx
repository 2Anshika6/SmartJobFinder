import { useState } from 'react'
import {
  useCompanies,
  useCareerSources,
  useCoverage,
  useImportConfiguredTracker,
  useImportTrackerFile,
  useResolvePortals,
  useApproveSource,
  useRejectSource,
  useStartScrape,
} from '../api/hooks'
import { Badge, Button, Card, ErrorNote, PageHeading, Spinner } from '../components/ui'
import type { ImportResult, ReviewStatus } from '../api/types'
import { useAuth } from '../context/auth'

export function CompaniesPage() {
  const canManageCatalog = useAuth().profile?.operator
  const companies = useCompanies()
  const coverage = useCoverage()
  const resolve = useResolvePortals()
  const scrape = useStartScrape()
  const [statusFilter, setStatusFilter] = useState<ReviewStatus>('PENDING')
  const sources = useCareerSources(statusFilter)
  const approve = useApproveSource()
  const reject = useRejectSource()

  const noCompaniesYet = companies.data?.length === 0

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <PageHeading title={canManageCatalog ? 'Companies & career sources' : 'Companies'} />
        {canManageCatalog && <div className="flex flex-wrap gap-2">
          <Button variant="secondary" onClick={() => resolve.mutate(false)} disabled={resolve.isPending}>
            {resolve.isPending ? <Spinner /> : 'Resolve portals'}
          </Button>
          <Button variant="secondary" onClick={() => scrape.mutate()} disabled={scrape.isPending}>
            {scrape.isPending ? <Spinner /> : 'Scrape approved sources'}
          </Button>
        </div>}
      </div>
      {(resolve.isError || scrape.isError) && (
        <ErrorNote message={(resolve.error ?? scrape.error)?.message ?? 'Failed to start'} />
      )}

      {canManageCatalog && <TrackerImportSection highlight={noCompaniesYet} />}

      {canManageCatalog && noCompaniesYet && (
        <Card className="border-amber-300 bg-amber-50 dark:border-amber-900 dark:bg-amber-950/40">
          <p className="text-sm text-amber-800 dark:text-amber-300">
            No companies yet. Import your tracker above, then <strong>Resolve portals</strong>, approve the
            candidates it finds below, and <strong>Scrape approved sources</strong> to pull in jobs.
          </p>
        </Card>
      )}

      {coverage.data && (
        <Card className="flex flex-wrap gap-6 text-sm">
          <Stat label="Companies" value={coverage.data.companies} />
          <Stat label="Approved source" value={coverage.data.withApprovedSource} />
          <Stat label="Pending review only" value={coverage.data.pendingReviewOnly} />
          <Stat label="No source found" value={coverage.data.noSource.length} />
        </Card>
      )}

      <Card>
        <div className="mb-3 flex flex-wrap items-center gap-2">
          <h2 className="text-base font-semibold">Career source review</h2>
          <div className="ml-auto flex gap-1">
            {(['PENDING', 'APPROVED', 'REJECTED'] as ReviewStatus[]).map((s) => (
              <button
                key={s}
                onClick={() => setStatusFilter(s)}
                className={`rounded-md px-2 py-1 text-xs ${
                  statusFilter === s
                    ? 'bg-slate-900 text-white dark:bg-slate-100 dark:text-slate-900'
                    : 'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300'
                }`}
              >
                {s}
              </button>
            ))}
          </div>
        </div>
        <div className="space-y-2">
          {sources.isLoading && <Spinner />}
          {sources.data?.map((s) => (
            <div key={s.id} className="flex items-center justify-between rounded-md border border-slate-200 px-3 py-2 text-sm dark:border-slate-800">
              <div>
                <div className="font-medium">{s.companyName}</div>
                <div className="text-xs text-slate-500">
                  {s.atsVendor} · {s.boardToken} · <a href={s.portalUrl} target="_blank" rel="noreferrer" className="underline">portal ↗</a>
                </div>
                {s.evidence && <div className="mt-1 text-xs text-slate-400">{s.evidence}</div>}
              </div>
              <div className="flex items-center gap-2">
                {s.confidence && <Badge tone={s.confidence}>{s.confidence}</Badge>}
                {canManageCatalog && statusFilter === 'PENDING' && (
                  <>
                    <Button variant="secondary" onClick={() => approve.mutate({ id: s.id })}>
                      Approve
                    </Button>
                    <Button variant="danger" onClick={() => reject.mutate(s.id)}>
                      Reject
                    </Button>
                  </>
                )}
              </div>
            </div>
          ))}
          {sources.data?.length === 0 && <p className="text-sm text-slate-500">Nothing here.</p>}
        </div>
      </Card>

      <Card>
        <h2 className="mb-3 text-base font-semibold">All companies</h2>
        <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
          {companies.data?.map((c) => (
            <div key={c.id} className="rounded-md border border-slate-200 px-3 py-2 text-sm dark:border-slate-800">
              <div className="font-medium">{c.name}</div>
              {c.tier && <div className="text-xs text-slate-500">{c.tier}</div>}
            </div>
          ))}
        </div>
      </Card>
    </div>
  )
}

function TrackerImportSection({ highlight }: { highlight: boolean }) {
  const importConfigured = useImportConfiguredTracker()
  const importFile = useImportTrackerFile()
  const [result, setResult] = useState<ImportResult | null>(null)

  const onFile = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0]
    e.target.value = '' // lets the same filename be picked again
    if (!file) return
    setResult(await importFile.mutateAsync(file))
  }

  const onImportConfigured = async () => {
    setResult(await importConfigured.mutateAsync())
  }

  const pending = importConfigured.isPending || importFile.isPending

  return (
    <Card className={highlight ? 'border-amber-300 dark:border-amber-900' : undefined}>
      <h2 className="mb-1 text-base font-semibold">Import companies from tracker</h2>
      <p className="mb-3 text-xs text-slate-500">
        Reads a spreadsheet of target companies (name, careers URL, tier). Re-importing is safe — existing
        companies are updated in place, nothing is duplicated.
      </p>
      <div className="flex flex-wrap items-center gap-3">
        <Button variant="secondary" onClick={onImportConfigured} disabled={pending}>
          {importConfigured.isPending ? <Spinner /> : 'Import from server path'}
        </Button>
        <span className="text-xs text-slate-400">or</span>
        <label className="text-sm">
          <span className="sr-only">Upload tracker file</span>
          <input type="file" accept=".xlsx" onChange={onFile} disabled={pending} className="text-sm" />
        </label>
      </div>
      {(importConfigured.isError || importFile.isError) && (
        <div className="mt-2">
          <ErrorNote message={(importConfigured.error ?? importFile.error)?.message ?? 'Import failed'} />
        </div>
      )}
      {result && (
        <p className="mt-2 text-sm text-emerald-700 dark:text-emerald-400">
          Read {result.rowsRead} rows — {result.created} created, {result.updated} updated, {result.unchanged}{' '}
          unchanged.
          {result.warnings.length > 0 && ` ${result.warnings.length} warning(s): ${result.warnings.join('; ')}`}
        </p>
      )}
    </Card>
  )
}

function Stat({ label, value }: { label: string; value: number }) {
  return (
    <div>
      <div className="text-2xl font-bold">{value}</div>
      <div className="text-xs text-slate-500">{label}</div>
    </div>
  )
}
