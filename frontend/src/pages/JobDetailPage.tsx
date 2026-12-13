import { useState } from 'react'
import { useParams } from 'react-router-dom'
import {
  useJob,
  useMatch,
  useAtsDelta,
  useScanMaster,
  useScanVariant,
  useRequestTailoring,
  useVariant,
  useDownloadVariant,
  useApplications,
  useUpsertApplication,
} from '../api/hooks'
import { Badge, Button, Card, ErrorNote, ScoreBar, Spinner } from '../components/ui'
import { highlightEvidence } from '../lib/highlight'
import type { ApplicationStatus } from '../api/types'

const APPLICATION_STATUSES: ApplicationStatus[] = ['SAVED', 'APPLIED', 'INTERVIEWING', 'OFFER', 'REJECTED', 'WITHDRAWN']

export function JobDetailPage() {
  const { jobId } = useParams()
  const id = jobId ? Number(jobId) : undefined

  const job = useJob(id)
  const match = useMatch(id)

  if (job.isLoading) return <Spinner />
  if (job.isError || !job.data) return <ErrorNote message="Job not found." />

  const { summary, skills, jdRaw } = job.data
  const extractionStatus = job.data.extractionStatus
  const evidenceSpans = skills.map((s) => s.evidenceSpan).filter((s): s is string => !!s)

  return (
    <div className="grid gap-4 lg:grid-cols-3">
      {extractionStatus === 'PENDING' && <p className="text-sm text-slate-500 lg:col-span-3">Extracting job requirements…</p>}
      {extractionStatus === 'FAILED' && <div className="lg:col-span-3"><ErrorNote message="Job requirement extraction failed." /></div>}
      <div className="space-y-4 lg:col-span-2">
        <Card>
          <div className="flex items-start justify-between">
            <div>
              <h1 className="text-xl font-semibold">{summary.title}</h1>
              <p className="text-slate-500">
                {summary.companyName}
                {summary.location ? ` · ${summary.location}` : ''}
                {summary.remoteType ? ` · ${summary.remoteType}` : ''}
              </p>
            </div>
            {summary.applyUrl && (
              <a href={summary.applyUrl} target="_blank" rel="noreferrer">
                <Button variant="secondary">Open posting ↗</Button>
              </a>
            )}
          </div>
          {id !== undefined && <ApplicationControl jobId={id} />}
        </Card>

        <Card>
          <h2 className="mb-2 text-base font-semibold">Job description</h2>
          <p className="mb-3 text-xs text-slate-500">Highlighted text is what every extracted skill traces back to.</p>
          <div className="max-h-96 overflow-y-auto whitespace-pre-wrap text-sm leading-relaxed">
            {highlightEvidence(jdRaw, evidenceSpans)}
          </div>
        </Card>

        <Card>
          <h2 className="mb-3 text-base font-semibold">Extracted skills</h2>
          <div className="flex flex-wrap gap-2">
            {skills.map((s) => (
              <span
                key={s.skill}
                className={`rounded-full border px-2 py-1 text-xs ${
                  s.requirement === 'REQUIRED'
                    ? 'border-slate-400 dark:border-slate-500'
                    : 'border-dashed border-slate-300 text-slate-500 dark:border-slate-700'
                }`}
                title={s.evidenceSpan ?? undefined}
              >
                {s.skill} {s.requirement === 'PREFERRED' && '(preferred)'}
              </span>
            ))}
            {skills.length === 0 && <p className="text-sm text-slate-500">Not extracted yet.</p>}
          </div>
        </Card>
      </div>

      <div className="space-y-4">
        <FitCard fitScore={match.data} loading={match.isLoading} />
        {id !== undefined && <TailorCard jobId={id} />}
        {id !== undefined && <AtsCard jobId={id} />}
      </div>
    </div>
  )
}

function ApplicationControl({ jobId }: { jobId: number }) {
  const applications = useApplications()
  const upsert = useUpsertApplication()
  const current = applications.data?.find((a) => a.jobId === jobId)

  return (
    <div className="mt-3 flex items-center gap-2">
      <span className="text-sm text-slate-500">Status:</span>
      <select
        value={current?.status ?? 'SAVED'}
        onChange={(e) => upsert.mutate({ jobId, status: e.target.value as ApplicationStatus })}
        className="rounded-md border border-slate-300 px-2 py-1 text-sm dark:border-slate-700 dark:bg-slate-800"
      >
        {APPLICATION_STATUSES.map((s) => (
          <option key={s} value={s}>
            {s}
          </option>
        ))}
      </select>
      {current?.appliedAt && <span className="text-xs text-slate-500">Applied {new Date(current.appliedAt).toLocaleDateString()}</span>}
    </div>
  )
}

function FitCard({ fitScore, loading }: { fitScore: ReturnType<typeof useMatch>['data']; loading: boolean }) {
  return (
    <Card>
      <div className="mb-3 flex items-center justify-between">
        <h2 className="text-base font-semibold">Why you match</h2>
        {loading && <Spinner />}
      </div>
      {!fitScore && !loading && (
        <p className="text-sm text-slate-500">No fit score yet — it's computed automatically once the JD is extracted.</p>
      )}
      {fitScore && (
        <div className="space-y-3">
          <div className="flex items-center justify-between">
            <span className="text-2xl font-bold">{Math.round(fitScore.fitScore)}</span>
            <Badge tone={fitScore.recommendation}>{fitScore.recommendation.replace('_', ' ')}</Badge>
          </div>
          <div className="space-y-2">
            {Object.entries(fitScore.subscores).map(([key, value]) => (
              <ScoreBar key={key} label={key} value={value} />
            ))}
          </div>
          <SkillList label="Matched" skills={fitScore.matchedSkills} tone="text-emerald-700 dark:text-emerald-400" />
          <SkillList label="Partial" skills={fitScore.partialSkills} tone="text-amber-700 dark:text-amber-400" />
          <SkillList label="Missing" skills={fitScore.missingSkills} tone="text-red-700 dark:text-red-400" />
        </div>
      )}
    </Card>
  )
}

function SkillList({ label, skills, tone }: { label: string; skills: string[]; tone: string }) {
  if (skills.length === 0) return null
  return (
    <div className="text-sm">
      <span className={`font-medium ${tone}`}>{label}:</span> {skills.join(', ')}
    </div>
  )
}

function TailorCard({ jobId }: { jobId: number }) {
  const requestTailoring = useRequestTailoring(jobId)
  const [variantId, setVariantId] = useState<number>()
  const variant = useVariant(variantId, { poll: true })
  const download = useDownloadVariant(variantId)

  const status = variant.data?.claimGuardStatus

  return (
    <Card>
      <h2 className="mb-3 text-base font-semibold">Tailor resume</h2>
      <Button
        onClick={() => requestTailoring.mutate(undefined, { onSuccess: (v) => setVariantId(v.id) })}
        disabled={requestTailoring.isPending || (variantId !== undefined && status === 'PENDING')}
      >
        {requestTailoring.isPending ? <Spinner /> : 'Generate tailored resume'}
      </Button>
      {requestTailoring.isError && <div className="mt-2"><ErrorNote message={requestTailoring.error.message} /></div>}

      {variantId && (
        <div className="mt-3 space-y-2 text-sm">
          {status === 'PENDING' && (
            <div className="flex items-center gap-2 text-slate-500">
              <Spinner /> Tailoring your resume…
            </div>
          )}
          {status === 'PASSED' && (
            <div className="space-y-2">
              <Badge tone="PASSED">Skill claim check passed</Badge>
              {variant.data?.downloadable && (
                <Button variant="secondary" disabled={download.isPending}
                  onClick={() => download.mutate(undefined, { onSuccess: ({ url }) => window.location.assign(url) })}>
                  Download DOCX
                </Button>
              )}
              {download.error && <ErrorNote message={download.error.message} />}
              {(variant.data?.diffJson.edits as { section: string; original: string; revised: string; rationale: string }[] | undefined)?.map(
                (edit, i) => (
                  <div key={i} className="rounded-md border border-slate-200 p-2 text-xs dark:border-slate-800">
                    <div className="font-medium text-slate-500">{edit.section}</div>
                    <div className="text-red-600 line-through dark:text-red-400">{edit.original}</div>
                    <div className="text-emerald-700 dark:text-emerald-400">{edit.revised}</div>
                    <div className="mt-1 text-slate-500">{edit.rationale}</div>
                  </div>
                ),
              )}
            </div>
          )}
          {status === 'REJECTED' && (
            <div>
              <Badge tone="REJECTED">Claim guard rejected — no file produced</Badge>
              <p className="mt-1 text-xs text-slate-500">
                Violations: {((variant.data?.diffJson.violations as string[] | undefined) ?? []).join(', ') || 'none listed'}
              </p>
            </div>
          )}
          {status === 'FAILED' && (
            <ErrorNote message={String(variant.data?.diffJson.failure ?? 'Tailoring failed. Try again.')} />
          )}
          {variant.error && <ErrorNote message={variant.error.message} />}
        </div>
      )}
    </Card>
  )
}

function AtsCard({ jobId }: { jobId: number }) {
  const scanMaster = useScanMaster(jobId)
  const scanVariant = useScanVariant(jobId)
  const delta = useAtsDelta(jobId)
  const [variantIdInput, setVariantIdInput] = useState('')

  return (
    <Card>
      <h2 className="mb-3 text-base font-semibold">ATS scan</h2>
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="secondary" onClick={() => scanMaster.mutate()} disabled={scanMaster.isPending}>
          Scan master resume (before)
        </Button>
        <input
          placeholder="variant id"
          value={variantIdInput}
          onChange={(e) => setVariantIdInput(e.target.value)}
          className="w-24 rounded-md border border-slate-300 px-2 py-1 text-sm dark:border-slate-700 dark:bg-slate-800"
        />
        <Button
          variant="secondary"
          onClick={() => variantIdInput && scanVariant.mutate(Number(variantIdInput))}
          disabled={scanVariant.isPending || !variantIdInput}
        >
          Scan tailored variant (after)
        </Button>
      </div>

      {delta.data && (
        <div className="mt-4 space-y-2 text-sm">
          <div className="flex items-center gap-4">
            <div>
              <div className="text-xs text-slate-500">Before</div>
              <div className="text-xl font-bold">{Math.round(delta.data.beforeScore)}</div>
            </div>
            <div className="text-2xl text-slate-400">→</div>
            <div>
              <div className="text-xs text-slate-500">After</div>
              <div className="text-xl font-bold">{Math.round(delta.data.afterScore)}</div>
            </div>
            <div className={`ml-auto text-lg font-bold ${delta.data.delta >= 0 ? 'text-emerald-600' : 'text-red-600'}`}>
              {delta.data.delta >= 0 ? '+' : ''}
              {delta.data.delta.toFixed(1)}
            </div>
          </div>
        </div>
      )}
      {!delta.data && <p className="mt-2 text-xs text-slate-500">Scan both the master and a passed tailored variant to see the delta.</p>}
    </Card>
  )
}
