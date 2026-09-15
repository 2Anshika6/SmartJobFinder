import { Navigate, Route, Routes } from 'react-router-dom'
import { Layout } from './components/Layout'
import { JobsPage } from './pages/JobsPage'
import { JobDetailPage } from './pages/JobDetailPage'
import { CompaniesPage } from './pages/CompaniesPage'
import { SkillGapPage } from './pages/SkillGapPage'
import { ApplicationsPage } from './pages/ApplicationsPage'
import { RunsPage } from './pages/RunsPage'
import { ProfilePage } from './pages/ProfilePage'

function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route index element={<Navigate to="/jobs" replace />} />
        <Route path="/jobs" element={<JobsPage />} />
        <Route path="/jobs/:jobId" element={<JobDetailPage />} />
        <Route path="/companies" element={<CompaniesPage />} />
        <Route path="/skill-gap" element={<SkillGapPage />} />
        <Route path="/applications" element={<ApplicationsPage />} />
        <Route path="/runs" element={<RunsPage />} />
        <Route path="/profile" element={<ProfilePage />} />
        <Route path="*" element={<Navigate to="/jobs" replace />} />
      </Route>
    </Routes>
  )
}

export default App
