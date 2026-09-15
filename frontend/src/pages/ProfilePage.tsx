import { useState } from 'react'
import { useProfiles, useUpsertProfile, useUserSkills, useConfirmSkill, useResume, useUploadResume } from '../api/hooks'
import { useCurrentUser } from '../context/UserContext'
import { Button, Card, ErrorNote, Spinner } from '../components/ui'
import type { UserProfile, UserSkillView } from '../api/types'

const emptyForm = { name: '', email: '', totalYoe: '', targetRoles: '', targetLocations: '' }

export function ProfilePage() {
  const { userId, setUserId } = useCurrentUser()
  const profiles = useProfiles()
  const upsert = useUpsertProfile()
  const [editingId, setEditingId] = useState<number | null>(null)
  const [form, setForm] = useState(emptyForm)

  const startEdit = (p: UserProfile) => {
    setEditingId(p.id)
    setForm({
      name: p.name,
      email: p.email,
      totalYoe: p.totalYoe != null ? String(p.totalYoe) : '',
      targetRoles: p.targetRoles.join(', '),
      targetLocations: p.targetLocations.join(', '),
    })
  }

  const cancelEdit = () => {
    setEditingId(null)
    setForm(emptyForm)
  }

  const onSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    const profile = await upsert.mutateAsync({
      name: form.name,
      email: form.email,
      totalYoe: form.totalYoe ? Number(form.totalYoe) : null,
      targetRoles: splitList(form.targetRoles),
      targetLocations: splitList(form.targetLocations),
    })
    setUserId(profile.id)
    cancelEdit()
  }

  return (
    <div className="space-y-6">
      <Card>
        <h2 className="mb-3 text-base font-semibold">{editingId ? 'Edit profile' : 'Create profile'}</h2>
        {editingId && (
          <p className="mb-3 text-xs text-slate-500">
            Editing matches by email — changing the email here creates a separate profile instead of renaming
            this one.
          </p>
        )}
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
              required
              type="email"
              value={form.email}
              onChange={(e) => setForm({ ...form, email: e.target.value })}
              className="rounded-md border border-slate-300 px-2 py-1 dark:border-slate-700 dark:bg-slate-800"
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
          <Button type="submit" disabled={upsert.isPending}>
            {upsert.isPending ? <Spinner /> : editingId ? 'Save changes' : 'Create'}
          </Button>
          {editingId && (
            <Button type="button" variant="secondary" onClick={cancelEdit}>
              Cancel
            </Button>
          )}
        </form>
        {upsert.isError && <div className="mt-2"><ErrorNote message={upsert.error.message} /></div>}
      </Card>

      <Card>
        <h2 className="mb-3 text-base font-semibold">Existing profiles</h2>
        {profiles.isLoading && <Spinner />}
        {profiles.data && profiles.data.length === 0 && <p className="text-sm text-slate-500">None yet — create one above.</p>}
        <ul className="divide-y divide-slate-200 dark:divide-slate-800">
          {profiles.data?.map((p) => (
            <li key={p.id} className="flex items-center justify-between gap-3 py-2">
              <div>
                <div className="font-medium">{p.name}</div>
                <div className="text-sm text-slate-500">{p.email}</div>
                <div className="mt-0.5 text-xs text-slate-400">
                  {p.totalYoe != null ? `${p.totalYoe} YoE` : 'YoE not set'}
                  {p.targetRoles.length > 0 && ` · ${p.targetRoles.join(', ')}`}
                  {p.targetLocations.length > 0 && ` · ${p.targetLocations.join(', ')}`}
                </div>
              </div>
              <div className="flex shrink-0 items-center gap-2">
                <Button variant="secondary" onClick={() => startEdit(p)}>
                  Edit
                </Button>
                <Button variant={userId === p.id ? 'primary' : 'secondary'} onClick={() => setUserId(p.id)}>
                  {userId === p.id ? 'Active' : 'Use this profile'}
                </Button>
              </div>
            </li>
          ))}
        </ul>
      </Card>

      {userId && <ResumeSection userId={userId} />}
      {userId && <SkillsSection userId={userId} />}
    </div>
  )
}

function splitList(value: string): string[] {
  return value
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
}

function ResumeSection({ userId }: { userId: number }) {
  const resume = useResume(userId)
  const upload = useUploadResume(userId)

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

function SkillsSection({ userId }: { userId: number }) {
  const skills = useUserSkills(userId)
  return (
    <Card>
      <h2 className="mb-3 text-base font-semibold">Skills</h2>
      <p className="mb-3 text-xs text-slate-500">
        Seeded from your resume. Proficiency is never guessed — confirm it yourself so the fit scorer can use it.
      </p>
      <div className="space-y-2">
        {skills.data?.map((s) => (
          <SkillRow key={s.id} userId={userId} skill={s} />
        ))}
        {skills.data?.length === 0 && <p className="text-sm text-slate-500">No skills yet — upload a resume first.</p>}
      </div>
    </Card>
  )
}

function SkillRow({ userId, skill }: { userId: number; skill: UserSkillView }) {
  const confirm = useConfirmSkill(userId)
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
