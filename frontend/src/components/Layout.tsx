import { NavLink, Outlet } from 'react-router-dom'
import { useCurrentUser } from '../context/UserContext'
import { useProfiles } from '../api/hooks'

const navItems = [
  { to: '/jobs', label: 'Jobs' },
  { to: '/companies', label: 'Companies' },
  { to: '/skill-gap', label: 'Skill Gap' },
  { to: '/applications', label: 'Applications' },
  { to: '/runs', label: 'Runs' },
  { to: '/profile', label: 'Profile' },
]

export function Layout() {
  const { userId } = useCurrentUser()
  const profiles = useProfiles()
  const activeProfile = profiles.data?.find((p) => p.id === userId)

  return (
    <div className="min-h-screen">
      <header className="border-b border-slate-200 dark:border-slate-800">
        <div className="mx-auto flex max-w-6xl items-center gap-6 px-4 py-3">
          <span className="text-lg font-semibold tracking-tight">JobFit</span>
          <nav className="flex gap-1">
            {navItems.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                className={({ isActive }) =>
                  `rounded-md px-3 py-1.5 text-sm font-medium transition-colors ${
                    isActive
                      ? 'bg-slate-900 text-white dark:bg-slate-100 dark:text-slate-900'
                      : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800'
                  }`
                }
              >
                {item.label}
              </NavLink>
            ))}
          </nav>
          <div className="ml-auto text-sm text-slate-500">
            {userId ? (
              activeProfile?.name ?? `Profile #${userId}`
            ) : (
              <NavLink to="/profile" className="text-amber-600 underline dark:text-amber-400">
                No profile selected — create one
              </NavLink>
            )}
          </div>
        </div>
      </header>
      <main className="mx-auto max-w-6xl px-4 py-6">
        <Outlet />
      </main>
    </div>
  )
}
