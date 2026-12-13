import { Bar, BarChart, CartesianGrid, ResponsiveContainer, XAxis, YAxis, Tooltip } from 'recharts'
import { useSkillGap } from '../api/hooks'
import { Card, ErrorNote, PageHeading, Spinner } from '../components/ui'

export function SkillGapPage() {
  const skillGap = useSkillGap()

  return (
    <div className="space-y-4">
      <PageHeading title="Skill gaps" description="See which skills are missing from your profile and how often open jobs ask for them." />
      {skillGap.isError && <ErrorNote message="Skill gaps couldn’t load." />}
      <Card>
        {skillGap.isLoading && <Spinner />}
        {skillGap.data && skillGap.data.length === 0 && (
          <p className="text-sm text-slate-500">No skill gaps to show for your current job matches.</p>
        )}
        {skillGap.data && skillGap.data.length > 0 && (
          <div style={{ width: '100%', height: Math.max(240, skillGap.data.length * 32) }}>
            <ResponsiveContainer>
              <BarChart data={skillGap.data} layout="vertical" margin={{ left: 24 }}>
                <CartesianGrid strokeDasharray="3 3" horizontal={false} />
                <XAxis type="number" allowDecimals={false} />
                <YAxis type="category" dataKey="skill" width={120} />
                <Tooltip formatter={(value) => [`${value} jobs`, 'Requested in']} />
                <Bar dataKey="jobCount" fill="var(--accent)" radius={[0, 4, 4, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>
        )}
      </Card>
    </div>
  )
}
