import { useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import {
  useJob,
  useMatch,
  useAtsDelta,
  useAtsHistory,
  useScanMaster,
  useScanVariant,
  useRequestTailoring,
  useResume,
  useUploadResume,
  useVariant,
  useDownloadVariant,
  useApplications,
  useUpsertApplication,
} from '../api/hooks'
import { ApiError } from '../api/client'
import { Badge, Button, Card, ErrorNote, ScoreBar, Spinner } from '../components/ui'
import { Icon } from '../components/Icon'
import { applicationLabels, recommendationLabels, workModes } from '../lib/labels'
import { highlightEvidence } from '../lib/highlight'
import type { ApplicationStatus, ScanView } from '../api/types'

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
      <Link to="/jobs" className="text-link lg:col-span-3"><Icon name="back" size={17} /> Back to jobs</Link>
      {extractionStatus === 'PENDING' && <p className="text-sm text-slate-500 lg:col-span-3">Extracting job requirements…</p>}
      {extractionStatus === 'FAILED' && <div className="lg:col-span-3"><ErrorNote message="Job requirement extraction failed." /></div>}
      <div className="space-y-4 lg:col-span-2">
        <Card>
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div>
              <h1 className="text-2xl font-bold tracking-tight">{summary.title}</h1>
              <p className="text-slate-500">
                {summary.companyName}
                {summary.location ? ` · ${summary.location}` : ''}
                {summary.remoteType ? ` · ${workModes[summary.remoteType]}` : ''}
              </p>
            </div>
            {summary.applyUrl && (
              <a href={summary.applyUrl} target="_blank" rel="noreferrer" className="ui-button ui-button-primary">
                View job posting <Icon name="external" size={16} />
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
          <h2 className="mb-3 text-base font-semibold">Skills mentioned in this job</h2>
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
        {id !== undefined && <TailorCard key={id} jobId={id} />}
        {id !== undefined && <AtsCard key={id} jobId={id} />}
      </div>
    </div>
  )
}

function ApplicationControl({ jobId }: { jobId: number }) {
  const applications = useApplications()
  const upsert = useUpsertApplication()
  const current = applications.data?.find((a) => a.jobId === jobId)

  return (
    <div className="mt-4 space-y-2 border-t border-slate-200 pt-3 dark:border-slate-700">
      <label className="flex flex-wrap items-center gap-2 text-sm">
        Application status
        <select
          value={current?.status ?? ''}
          disabled={applications.isPending || applications.isError || upsert.isPending}
          onChange={(e) => upsert.mutate({ jobId, status: e.target.value as ApplicationStatus })}
          className="rounded-md border border-slate-300 px-2 py-1 text-sm dark:border-slate-700 dark:bg-slate-800"
        >
          <option value="" disabled>Choose a status</option>
          {APPLICATION_STATUSES.map((s) => (
            <option key={s} value={s}>{applicationLabels[s]}</option>
          ))}
        </select>
      </label>
      {current?.appliedAt && <span className="text-xs text-slate-500">Applied {new Date(current.appliedAt).toLocaleDateString()}</span>}
      {applications.isError && <ErrorNote message="Application status couldn’t load." />}
      {upsert.isError && <ErrorNote message={upsert.error.message} />}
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
            <span className="fit-score"><strong>{Math.round(fitScore.fitScore)}</strong> / 100 fit</span>
            <Badge tone={fitScore.recommendation}>{recommendationLabels[fitScore.recommendation]}</Badge>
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
  const resume = useResume()
  const upload = useUploadResume()
  const requestTailoring = useRequestTailoring(jobId)
  const [invalidFile, setInvalidFile] = useState(false)
  const [variantId, setVariantId] = useState<number>()
  const variant = useVariant(variantId, { poll: true })
  const download = useDownloadVariant(variantId)

  const status = variant.data?.claimGuardStatus
  const noResume = resume.error instanceof ApiError && resume.error.status === 404
  const canTailor = resume.data?.supportsTailoring ?? Boolean(resume.data?.filename.toLowerCase().endsWith('.docx'))

  return (
    <Card>
      <h2 className="mb-3 text-base font-semibold">Tailor resume</h2>
      {resume.isPending && <p className="text-sm">Checking your resume…</p>}
      {resume.isError && !noResume && (
        <div className="space-y-2">
          <ErrorNote message="Couldn’t check your uploaded resume." />
          <Button variant="secondary" onClick={() => void resume.refetch()} disabled={resume.isFetching}>Try again</Button>
        </div>
      )}
      {!resume.isPending && (noResume || (resume.data && !canTailor)) && (
        <div className="space-y-3 text-sm">
          <p>{resume.data
            ? `Your current resume is ${resume.data.filename}. Upload a Word (.docx) copy to use for tailoring and future ATS scans.`
            : 'Upload a Word (.docx) resume to get started.'}</p>
          <label className="block font-medium">
            Upload Word resume
            <input
              type="file"
              accept=".docx"
              disabled={upload.isPending}
              className="mt-1 block max-w-full file:mr-2 file:rounded-lg file:bg-violet-100 file:px-3 file:py-2 file:font-medium file:text-violet-800"
              onChange={(event) => {
                const file = event.target.files?.[0]
                event.target.value = ''
                if (!file) return
                const isWord = file.name.toLowerCase().endsWith('.docx')
                setInvalidFile(!isWord)
                upload.reset()
                if (isWord) upload.mutate(file, { onSuccess: () => requestTailoring.reset() })
              }}
            />
          </label>
          {invalidFile && <ErrorNote message="Choose a Word (.docx) file." />}
        </div>
      )}
      {upload.isPending && <p className="mt-2 text-sm" role="status">Uploading and reading your resume…</p>}
      {upload.isError && <div className="mt-2"><ErrorNote message={upload.error.message} /></div>}
      {canTailor && (
        <>
          <p className="mb-3 break-words text-sm">Using {resume.data?.filename}</p>
          <Button
            onClick={() => requestTailoring.mutate(undefined, { onSuccess: (v) => setVariantId(v.id) })}
            disabled={resume.isError || upload.isPending || requestTailoring.isPending || status === 'PENDING'}
          >
            {requestTailoring.isPending ? 'Starting tailoring…' : 'Generate tailored resume'}
          </Button>
        </>
      )}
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
  const scanVariant = useScanVariant()
  const history = useAtsHistory(jobId)
  const delta = useAtsDelta(jobId)
  const [variantIdInput, setVariantIdInput] = useState('')
  const variantId = Number(variantIdInput)
  const validVariantId = Number.isSafeInteger(variantId) && variantId > 0
  const scanning = scanMaster.isPending || scanVariant.isPending
  const scans = [...(history.data ?? []), scanMaster.data, scanVariant.data]
    .filter((scan): scan is ScanView => scan?.jobId === jobId)
    .sort((a, b) => Date.parse(b.scannedAt) - Date.parse(a.scannedAt) || b.id - a.id)
  const before = scans.find((scan) => scan.phase === 'BEFORE')
  const after = scans.find((scan) => scan.phase === 'AFTER')
  const comparisonMissing = delta.error instanceof ApiError && delta.error.status === 404

  return (
    <Card className="space-y-4">
      <h2 className="text-base font-semibold">ATS scan</h2>
      <div className="grid justify-items-start gap-3">
        <Button variant="secondary" onClick={() => scanMaster.mutate()} disabled={scanning}>
          {scanMaster.isPending ? 'Scanning original resume…' : 'Scan original resume'}
        </Button>
        {scanMaster.isError && <ErrorNote message={scanMaster.error.message} />}
        <form className="flex flex-wrap items-end gap-2" onSubmit={(event) => {
          event.preventDefault()
          if (validVariantId && !scanning) scanVariant.mutate(variantId)
        }}>
          <label className="grid gap-1 text-sm">
            Tailored resume ID
            <input
              type="number"
              min={1}
              step={1}
              value={variantIdInput}
              onChange={(event) => setVariantIdInput(event.target.value)}
              className="w-28 rounded-md border border-slate-300 px-2 py-2 dark:border-slate-700 dark:bg-slate-800"
            />
          </label>
          <Button type="submit" variant="secondary" disabled={scanning || !validVariantId}>
            {scanVariant.isPending ? 'Scanning tailored resume…' : 'Scan tailored resume'}
          </Button>
        </form>
        {scanVariant.isError && <ErrorNote message={scanVariant.error.message} />}
        {scanVariant.data && scanVariant.data.jobId !== jobId && (
          <Link className="text-link" to={`/jobs/${scanVariant.data.jobId}`}>View this scan on its job page</Link>
        )}
      </div>

      <div className="space-y-3" aria-live="polite" aria-busy={scanning}>
        {history.isLoading && !before && !after && <p className="text-sm">Loading saved scans…</p>}
        {history.isError && <ErrorNote message="Saved ATS scans couldn’t load." />}
        {history.isSuccess && !before && !after && <p className="text-sm">Scan your resume to see its ATS score and missing keywords.</p>}
        {before && <AtsResult scan={before} />}
        {after && <AtsResult scan={after} />}
      </div>

      {delta.data && (
        <section className="space-y-2 border-t border-slate-200 pt-3 text-sm dark:border-slate-700">
          <h3 className="font-semibold">Before-and-after comparison</h3>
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
        </section>
      )}
      {delta.error && (!comparisonMissing || (before && after)) && <ErrorNote message={delta.error.message} />}
    </Card>
  )
}

const atsSubscoreLabels: Record<string, string> = {
  hardSkillCoverage: 'Required skills',
  preferredSkillCoverage: 'Preferred skills',
  titleAlignment: 'Job title alignment',
  experienceMatch: 'Experience match',
  parseability: 'Text readability',
  sectionCompleteness: 'Resume sections',
  formattingHygiene: 'Formatting',
}

function AtsResult({ scan }: { scan: ScanView }) {
  const title = scan.phase === 'BEFORE' ? 'Original resume' : 'Tailored resume'
  return (
    <section className="space-y-3 rounded-xl border border-slate-200 p-3 text-sm dark:border-slate-700">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="font-semibold">{title}</h3>
        <p><strong className="text-xl">{scan.totalScore.toFixed(1)}</strong> / 100 ATS score</p>
      </div>
      <p className="text-xs">Scanned {new Date(scan.scannedAt).toLocaleString()}</p>
      {scan.missingKeywords.length > 0 && (
        <div>
          <h4 className="font-semibold">Missing keywords</h4>
          <p className="break-words">{scan.missingKeywords.join(', ')}</p>
        </div>
      )}
      {scan.warnings.length > 0 && (
        <div>
          <h4 className="font-semibold">Resume warnings</h4>
          <ul className="list-disc space-y-1 pl-4">
            {scan.warnings.map((warning) => <li key={warning}>{warning}</li>)}
          </ul>
        </div>
      )}
      {Object.keys(scan.subscores).length > 0 && (
        <details className="space-y-2">
          <summary className="cursor-pointer font-semibold">Score breakdown</summary>
          {Object.entries(scan.subscores).map(([key, value]) => (
            <ScoreBar key={key} label={atsSubscoreLabels[key] ?? key} value={value} />
          ))}
        </details>
      )}
    </section>
  )
}
