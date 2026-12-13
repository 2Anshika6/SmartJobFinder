import type { ApplicationStatus, Recommendation, RemoteType } from '../api/types'

export const applicationLabels: Record<ApplicationStatus, string> = {
  SAVED: 'Saved',
  APPLIED: 'Applied',
  INTERVIEWING: 'Interviewing',
  OFFER: 'Offer',
  REJECTED: 'Rejected',
  WITHDRAWN: 'Withdrawn',
}

export const recommendationLabels: Record<Recommendation, string> = {
  STRONG_FIT: 'Strong fit',
  STRETCH: 'Stretch role',
  SKIP: 'Low fit',
}

export const workModes: Record<RemoteType, string> = {
  REMOTE: 'Remote',
  HYBRID: 'Hybrid',
  ONSITE: 'On-site',
}
