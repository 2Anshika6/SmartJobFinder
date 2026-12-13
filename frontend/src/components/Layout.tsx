import { useState } from 'react'
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom'
import { useAuth } from '../context/auth'
import { useMe } from '../api/hooks'
import { Icon, type IconName } from './Icon'

const mainLinks = [
  { to: '/jobs', label: 'Find jobs', icon: 'jobs' },
  { to: '/applications', label: 'Applications', icon: 'applications' },
  { to: '/skill-gap', label: 'Skill gaps', icon: 'skills' },
  { to: '/profile', label: 'Resume & profile', icon: 'profile' },
  { to: '/companies', label: 'Companies', icon: 'companies' },
] satisfies NavigationLink[]

const operatorLinks = [
  { to: '/companies', label: 'Companies & sources', icon: 'companies' },
  { to: '/runs', label: 'Import activity', icon: 'activity' },
] satisfies NavigationLink[]

type NavigationLink = { to: string; label: string; icon: IconName }

function NavigationLinks({ links }: { links: NavigationLink[] }) {
  return links.map(({ to, label, icon }) => (
    <NavLink key={to} to={to} className="nav-link">
      <Icon name={icon} size={19} />
      {label}
    </NavLink>
  ))
}

export function Brand() {
  return (
    <Link to="/" className="brand" aria-label="JobFit home">
      <span className="brand-mark"><Icon name="brand" size={23} /></span>
      JobFit
    </Link>
  )
}

export function Layout() {
  const { profile, logout } = useAuth()
  const me = useMe()
  const navigate = useNavigate()
  const location = useLocation()
  const [menuLocation, setMenuLocation] = useState<typeof location>()
  const open = menuLocation === location
  const name = me.data?.name ?? profile?.name ?? ''
  const initials = name.trim().split(/\s+/).filter(Boolean).slice(0, 2).map((part) => Array.from(part)[0]).join('').toUpperCase()

  return (
    <div className="workspace">
      <a className="skip-link" href="#main-content">Skip to content</a>
      <aside className="sidebar">
        <div className="sidebar-top">
          <Brand />
          <button type="button" className="mobile-menu" aria-label="Toggle navigation" aria-controls="sidebar-links"
            aria-expanded={open} onClick={() => setMenuLocation(open ? undefined : location)}>
            <Icon name="menu" />
          </button>
        </div>
        <div className="sidebar-content" id="sidebar-links" data-open={open}>
          <nav className="sidebar-nav" aria-label="Main navigation">
            <NavigationLinks links={profile?.operator ? mainLinks.slice(0, -1) : mainLinks} />
            {profile?.operator && (
              <div className="admin-nav">
                <p>Catalog tools</p>
                <NavigationLinks links={operatorLinks} />
              </div>
            )}
          </nav>
          <div className="sidebar-account">
            <Link to="/profile" className="account-link">
              <span className="avatar" aria-hidden="true">{initials || <Icon name="profile" size={16} />}</span>
              <span className="account-name">{name || 'Your profile'}</span>
            </Link>
            <button type="button" className="logout-button" aria-label="Sign out" title="Sign out"
              onClick={() => { logout(); navigate('/login') }}>
              <Icon name="logout" size={19} />
            </button>
          </div>
        </div>
      </aside>
      <main id="main-content" className="workspace-main" tabIndex={-1}>
        <Outlet />
      </main>
    </div>
  )
}
