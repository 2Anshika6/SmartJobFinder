import { useEffect, useState } from 'react'
import { useMe, useUpdateMe, useUserSkills, useConfirmSkill, useResume, useUploadResume } from '../api/hooks'
import { Button, Card, ErrorNote, Spinner } from '../components/ui'
import type { UserSkillView } from '../api/types'

const emptyForm = { name: '', totalYoe: '', targetRoles: '', targetLocations: '' }

export function ProfilePage() {
  const me = useMe()
  const update = useUpdateMe()
  const [form, setForm] = useState(emptyForm)

  // Seeds the form once the profile loads — after that the form owns its own state so typing isn't clobbered
  // by a background refetch.
  useEffect(() => {
    if (!me.data) return
    setForm({
      name: me.data.name,
      totalYoe: me.data.totalYoe != null ? String(me.data.totalYoe) : '',
      targetRoles: me.data.targetRoles.join(', '),
      targetLocations: me.data.targetLocations.join(', '),
    })
  }, [me.data])

  const onSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    await update.mutateAsync({
      name: form.name,
      totalYoe: form.totalYoe ? Number(form.totalYoe) : null,
      targetRoles: splitList(form.targetRoles),
      targetLocations: splitList(form.targetLocations),
    })
  }

  return (
    <div className="space-y-6">
      <Card>
        <h2 className="mb-3 text-base font-semibold">Your profile</h2>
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
              Total YoE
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

      <ResumeSection />
      <SkillsSection />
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
      <h2 className="mb-3 text-base font-semibold">Master resume</h2>
      {resume.data ? (
        <div className="text-sm">
          <div>
            {resume.data.filename} — uploaded {new Date(resume.data.uploadedAt).toLocaleString()}
          </div>
        </div>
      ) : (
        <p className="text-sm text-slate-500">No resume uploaded yet.</p>
      )}
      <div className="mt-3">
        <input type="file" accept=".pdf,.docx" onChange={onFile} disabled={upload.isPending} />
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
    <div className="flex items-center justify-between gap-3 rounded-md border border-slate-200 px-3 py-2 text-sm dark:border-slate-800">
      <div>
        <span className="font-medium">{skill.skill}</span>
        {skill.category && <span className="ml-2 text-xs text-slate-500">{skill.category}</span>}
      </div>
      <div className="flex items-center gap-2">
        {skill.proficiency ? (
          <span className="text-xs text-slate-500">Proficiency {skill.proficiency}/5</span>
        ) : (
          <span className="text-xs text-amber-600 dark:text-amber-400">Unconfirmed</span>
        )}
        {[1, 2, 3, 4, 5].map((n) => (
          <button
            key={n}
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
