import { Bar, BarChart, CartesianGrid, ResponsiveContainer, XAxis, YAxis, Tooltip } from 'recharts'
import { Link } from 'react-router-dom'
import { useSkillGap } from '../api/hooks'
import { useCurrentUser } from '../context/UserContext'
import { Card, Spinner } from '../components/ui'

export function SkillGapPage() {
  const { userId } = useCurrentUser()
  const skillGap = useSkillGap(userId)

  if (!userId)
    return (
      <p className="text-sm text-amber-600 dark:text-amber-400">
        <Link to="/profile" className="underline">
          Select a profile
        </Link>{' '}
        first.
      </p>
    )

  return (
    <div className="space-y-4">
      <h1 className="text-xl font-semibold">Skill gap</h1>
      <p className="text-sm text-slate-500">
        Missing skills ranked by how many currently-open jobs each one would unlock — the highest-leverage thing to learn next.
      </p>
      <Card>
        {skillGap.isLoading && <Spinner />}
        {skillGap.data && skillGap.data.length === 0 && (
          <p className="text-sm text-slate-500">No gaps found — either you match everything, or matches haven't been computed yet.</p>
        )}
        {skillGap.data && skillGap.data.length > 0 && (
          <div style={{ width: '100%', height: Math.max(240, skillGap.data.length * 32) }}>
            <ResponsiveContainer>
              <BarChart data={skillGap.data} layout="vertical" margin={{ left: 24 }}>
                <CartesianGrid strokeDasharray="3 3" horizontal={false} />
                <XAxis type="number" allowDecimals={false} />
                <YAxis type="category" dataKey="skill" width={120} />
                <Tooltip formatter={(value) => [`${value} jobs`, 'Unlocks']} />
                <Bar dataKey="jobCount" fill="#0f172a" radius={[0, 4, 4, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>
        )}
      </Card>
    </div>
  )
}
