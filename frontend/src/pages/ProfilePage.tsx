import { useState } from 'react'
import { useMe, useUpdateMe, useUserSkills, useConfirmSkill, useResume, useUploadResume } from '../api/hooks'
import { Button, Card, ErrorNote, PageHeading, Spinner } from '../components/ui'
import type { UserSkillView } from '../api/types'

export function ProfilePage() {
  const me = useMe()
  const update = useUpdateMe()
  const [draft, setForm] = useState<{
    name: string
    totalYoe: string
    targetRoles: string
    targetLocations: string
  }>()
  const form = draft ?? {
    name: me.data?.name ?? '',
    totalYoe: me.data?.totalYoe != null ? String(me.data.totalYoe) : '',
    targetRoles: me.data?.targetRoles.join(', ') ?? '',
    targetLocations: me.data?.targetLocations.join(', ') ?? '',
  }

  const onSubmit = (e: React.FormEvent) => {
    e.preventDefault()
    update.mutate({
      name: form.name,
      totalYoe: form.totalYoe ? Number(form.totalYoe) : null,
      targetRoles: splitList(form.targetRoles),
      targetLocations: splitList(form.targetLocations),
    }, { onSuccess: () => setForm(undefined) })
  }

  return (
    <div className="space-y-6">
      <PageHeading title="Resume & profile" description="Add your resume and review the skills JobFit uses to assess your fit." />
      <ResumeSection />
      <SkillsSection />
      <Card>
        <h2 className="mb-3 text-base font-semibold">Profile details</h2>
        {me.isLoading && <Spinner />}
        {me.data && (
          <form onSubmit={onSubmit} className="flex flex-wrap items-end gap-3">
            <label className="flex flex-col gap-1 text-sm">
              Name
              <input
                required
                value={form.name}
                onChange={(e) => setForm({ ...form, name: e.target.value })}
                className="rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
              />
            </label>
            <label className="flex flex-col gap-1 text-sm">
              Email
              <input
                disabled
                value={me.data.email}
                title="Your email is your login — there's no way to change it here yet."
                className="rounded-md border border-slate-200 bg-slate-50 px-2 py-1 text-slate-500 dark:border-slate-800 dark:bg-slate-900"
              />
            </label>
            <label className="flex flex-col gap-1 text-sm">
              Years of experience
              <input
                type="number"
                min={0}
                step="0.5"
                value={form.totalYoe}
                onChange={(e) => setForm({ ...form, totalYoe: e.target.value })}
                className="w-24 rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
              />
            </label>
            <label className="flex flex-col gap-1 text-sm">
              Target roles <span className="text-slate-400">(comma-separated)</span>
              <input
                value={form.targetRoles}
                onChange={(e) => setForm({ ...form, targetRoles: e.target.value })}
                placeholder="Backend Engineer, SDE II"
                className="w-56 rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
              />
            </label>
            <label className="flex flex-col gap-1 text-sm">
              Target locations <span className="text-slate-400">(comma-separated)</span>
              <input
                value={form.targetLocations}
                onChange={(e) => setForm({ ...form, targetLocations: e.target.value })}
                placeholder="Bengaluru, Remote"
                className="w-56 rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
              />
            </label>
            <Button type="submit" disabled={update.isPending}>
              {update.isPending ? <Spinner /> : 'Save changes'}
            </Button>
          </form>
        )}
        {update.isError && <div className="mt-2"><ErrorNote message={update.error.message} /></div>}
        {update.isSuccess && <p className="mt-2 text-sm text-emerald-700 dark:text-emerald-400">Saved.</p>}
      </Card>

    </div>
  )
}

function splitList(value: string): string[] {
  return value
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
}

function ResumeSection() {
  const resume = useResume()
  const upload = useUploadResume()

  const onFile = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0]
    if (file) upload.mutate(file)
  }

  return (
    <Card>
      <h2 className="mb-3 text-base font-semibold">Your resume</h2>
      <p className="mb-3 text-sm">PDF and Word (.docx) work for ATS scans. To tailor your resume for a job, upload a Word file.</p>
      {resume.isLoading ? <Spinner /> : resume.data ? (
        <div className="text-sm">
          <div>
            {resume.data.filename} — uploaded {new Date(resume.data.uploadedAt).toLocaleString()}
          </div>
        </div>
      ) : (
        <p className="text-sm text-slate-500">No resume uploaded yet.</p>
      )}
      <div className="mt-3">
        <label className="grid justify-items-start gap-2 text-sm">
          <span className="font-medium">{resume.data ? 'Replace resume' : 'Upload resume'} (PDF or Word)</span>
          <input type="file" accept=".pdf,.docx" onChange={onFile} disabled={upload.isPending}
            className="max-w-full file:mr-3 file:rounded-lg file:bg-violet-100 file:px-3 file:py-2 file:font-medium file:text-violet-800" />
        </label>
        {upload.isPending && <span className="ml-2 text-sm text-slate-500">Uploading &amp; parsing…</span>}
      </div>
      {upload.isError && <div className="mt-2"><ErrorNote message={upload.error.message} /></div>}
    </Card>
  )
}

function SkillsSection() {
  const skills = useUserSkills()
  return (
    <Card>
      <h2 className="mb-3 text-base font-semibold">Skills</h2>
      <p className="mb-3 text-xs text-slate-500">
        Seeded from your resume. Proficiency is never guessed — confirm it yourself so the fit scorer can use it.
      </p>
      <div className="space-y-2">
        {skills.data?.map((s) => (
          <SkillRow key={s.id} skill={s} />
        ))}
        {skills.data?.length === 0 && <p className="text-sm text-slate-500">No skills yet — upload a resume first.</p>}
      </div>
    </Card>
  )
}

function SkillRow({ skill }: { skill: UserSkillView }) {
  const confirm = useConfirmSkill()
  return (
    <div className="flex flex-wrap items-center justify-between gap-3 rounded-md border border-slate-200 px-3 py-2 text-sm dark:border-slate-800">
      <div>
        <span className="font-medium">{skill.skill}</span>
        {skill.category && <span className="ml-2 text-xs text-slate-500">{skill.category}</span>}
      </div>
      <div className="flex flex-wrap items-center gap-2">
        {skill.proficiency ? (
          <span className="text-xs text-slate-500">Proficiency {skill.proficiency}/5</span>
        ) : (
          <span className="text-xs text-amber-600 dark:text-amber-400">Unconfirmed</span>
        )}
        {[1, 2, 3, 4, 5].map((n) => (
          <button
            key={n}
            aria-label={`${skill.skill} proficiency ${n} out of 5`}
            aria-pressed={skill.proficiency === n}
            onClick={() => confirm.mutate({ skillId: skill.id, proficiency: n })}
            className={`h-5 w-5 rounded text-xs ${
              skill.proficiency === n
                ? 'bg-slate-900 text-white dark:bg-slate-100 dark:text-slate-900'
                : 'bg-slate-100 text-slate-500 hover:bg-slate-200 dark:bg-slate-800 dark:hover:bg-slate-700'
            }`}
          >
            {n}
          </button>
        ))}
      </div>
    </div>
  )
}
