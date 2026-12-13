// Mirrors the backend's DTOs (backend/src/main/java/com/jobfinder/**/*Dtos.java). Keep in sync by hand — there's
// no shared schema between the two yet (a reasonable next step, not done here).

export interface Company {
  id: number
  name: string
  tier?: string | null
  hqLocation?: string | null
  whyTarget?: string | null
  priority?: string | null
  status?: string | null
  linkedinSearchUrl?: string | null
  trackerCareersUrl?: string | null
  sourceRow?: number | null
  notes?: string | null
}

export type ReviewStatus = 'PENDING' | 'APPROVED' | 'REJECTED'
export type Confidence = 'HIGH' | 'MEDIUM' | 'LOW'
export type ScrapeStrategy = 'API' | 'JSON_POST' | 'HTML' | 'HEADLESS' | 'MANUAL'
export type AtsVendor =
  | 'GREENHOUSE'
  | 'LEVER'
  | 'ASHBY'
  | 'WORKDAY'
  | 'SMARTRECRUITERS'
  | 'ICIMS'
  | 'SUCCESSFACTORS'
  | 'ORACLE'
  | 'EIGHTFOLD'
  | 'DARWINBOX'
  | 'CUSTOM'
  | 'UNKNOWN'

export interface CareerSource {
  id: number
  companyId: number
  companyName: string
  atsVendor: AtsVendor
  portalUrl: string
  apiEndpoint?: string | null
  boardToken?: string | null
  scrapeStrategy: ScrapeStrategy
  reviewStatus: ReviewStatus
  confidence?: Confidence | null
  evidence?: string | null
  verifiedAt?: string | null
}

export interface Coverage {
  companies: number
  withApprovedSource: number
  pendingReviewOnly: number
  noSource: string[]
}

export interface ImportResult {
  runId: number
  rowsRead: number
  created: number
  updated: number
  unchanged: number
  warnings: string[]
}

export type PipelineRunStatus = 'RUNNING' | 'SUCCEEDED' | 'PARTIAL' | 'FAILED'

export interface PipelineRun {
  id: number
  kind: string
  status: PipelineRunStatus
  startedAt: string
  finishedAt?: string | null
  stats: Record<string, unknown>
  error?: string | null
}

export type RemoteType = 'ONSITE' | 'HYBRID' | 'REMOTE'
export type EmploymentType = 'FULL_TIME' | 'PART_TIME' | 'CONTRACT' | 'INTERNSHIP' | 'TEMPORARY'
export type RequirementLevel = 'REQUIRED' | 'PREFERRED'

export interface JobSummary {
  id: number
  companyId: number
  companyName: string
  title: string
  location?: string | null
  remoteType?: RemoteType | null
  applyUrl?: string | null
  postedAt?: string | null
  lastSeenAt: string
}

export interface SkillView {
  skill: string
  category?: string | null
  requirement: RequirementLevel
  confidence?: number | null
  evidenceSpan?: string | null
}

export interface JobDetail {
  extractionStatus: 'PENDING' | 'MODEL' | 'TAXONOMY' | 'DEGRADED' | 'FAILED' | null
  summary: JobSummary
  employmentType?: EmploymentType | null
  minYoe?: number | null
  maxYoe?: number | null
  jdRaw: string
  open: boolean
  skills: SkillView[]
}

export interface CreateJobRequest {
  companyId: number
  title: string
  location?: string | null
  remoteType?: RemoteType | null
  employmentType?: EmploymentType | null
  applyUrl?: string | null
  jdRaw: string
  minYoe?: number | null
  maxYoe?: number | null
}

/** A preview only — nothing is persisted until it's submitted as a CreateJobRequest. */
export interface JobUrlPreview {
  title: string
  jdRaw: string
  sourceUrl: string
}

export interface UserProfile {
  operator: boolean
  id: number
  name: string
  email: string
  totalYoe?: number | null
  targetRoles: string[]
  targetLocations: string[]
}

export interface UserSkillView {
  id: number
  skill: string
  category?: string | null
  proficiency?: number | null
  years?: number | null
  lastUsedAt?: string | null
  evidence?: string | null
}

export interface ResumeMasterView {
  supportsTailoring?: boolean
  id: number
  userId: number
  filename: string
  contentSha256: string
  parsedText: string
  parsedJson: Record<string, unknown>
  uploadedAt: string
}

export type ClaimGuardStatus = 'PENDING' | 'PASSED' | 'REJECTED' | 'FAILED'

export interface ResumeVariantView {
  id: number
  masterId: number
  jobId: number
  model: string
  promptVersion: string
  diffJson: Record<string, unknown>
  claimGuardStatus: ClaimGuardStatus
  downloadable: boolean
  createdAt: string
}

export type Recommendation = 'STRONG_FIT' | 'STRETCH' | 'SKIP'

export interface MatchView {
  jobId: number
  jobTitle: string
  companyId: number
  companyName: string
  fitScore: number
  subscores: Record<string, number>
  matchedSkills: string[]
  partialSkills: string[]
  missingSkills: string[]
  recommendation: Recommendation
  computedAt: string
}

export interface SkillGapEntry {
  skill: string
  jobCount: number
}

export type ResumeRef = 'MASTER' | 'VARIANT'
export type ScanPhase = 'BEFORE' | 'AFTER'

export interface ScanView {
  id: number
  jobId: number
  resumeRef: ResumeRef
  variantId?: number | null
  phase: ScanPhase
  totalScore: number
  subscores: Record<string, number>
  missingKeywords: string[]
  warnings: string[]
  scorerVersion: string
  scannedAt: string
}

export interface AtsDeltaView {
  jobId: number
  beforeScore: number
  afterScore: number
  delta: number
  beforeSubscores: Record<string, number>
  afterSubscores: Record<string, number>
  beforeMissingKeywords: string[]
  afterMissingKeywords: string[]
  scorerVersion: string
}

export type ApplicationStatus = 'SAVED' | 'APPLIED' | 'INTERVIEWING' | 'OFFER' | 'REJECTED' | 'WITHDRAWN'

export interface ApplicationView {
  id: number
  jobId: number
  jobTitle: string
  companyName: string
  variantId?: number | null
  status: ApplicationStatus
  appliedAt?: string | null
  notes?: string | null
  createdAt: string
}
