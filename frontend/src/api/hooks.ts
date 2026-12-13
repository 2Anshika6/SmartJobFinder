import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './client'
import type {
  ApplicationStatus,
  ApplicationView,
  AtsDeltaView,
  CareerSource,
  Company,
  Coverage,
  CreateJobRequest,
  ImportResult,
  JobDetail,
  JobSummary,
  JobUrlPreview,
  MatchView,
  PipelineRun,
  ReviewStatus,
  ScanView,
  ScrapeStrategy,
  SkillGapEntry,
  UserProfile,
  UserSkillView,
  ResumeMasterView,
  ResumeVariantView,
} from './types'

// --- auth ------------------------------------------------------------------------------------------------

interface AuthResponse {
  token: string
  profile: UserProfile
}

export const useRegister = () =>
  useMutation({
    mutationFn: (body: { name: string; email: string; password: string }) =>
      api.post<AuthResponse>('/auth/register', body),
  })

export const useLogin = () =>
  useMutation({
    mutationFn: (body: { email: string; password: string }) =>
      api.post<AuthResponse>('/auth/login', body),
  })

export const useGoogleSignIn = () =>
  useMutation({
    mutationFn: (idToken: string) => api.post<AuthResponse>('/auth/google', { idToken }),
  })

// --- companies -------------------------------------------------------------------------------------------

export const useCompanies = () => useQuery({ queryKey: ['companies'], queryFn: () => api.get<Company[]>('/companies') })

/** Imports from the tracker path configured on the backend (jobfit.tracker.path). Safe to re-run. */
export const useImportConfiguredTracker = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: () => api.post<ImportResult>('/ingest/tracker'),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['companies'] })
      qc.invalidateQueries({ queryKey: ['coverage'] })
    },
  })
}

/** Imports from an uploaded workbook instead of the server's configured path. Safe to re-run. */
export const useImportTrackerFile = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (file: File) => {
      const form = new FormData()
      form.set('file', file)
      return api.postForm<ImportResult>('/ingest/tracker', form)
    },
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['companies'] })
      qc.invalidateQueries({ queryKey: ['coverage'] })
    },
  })
}

// --- career sources / portal resolution ------------------------------------------------------------------

export const useCareerSources = (status?: ReviewStatus) =>
  useQuery({
    queryKey: ['career-sources', status ?? 'ALL'],
    queryFn: () => api.get<CareerSource[]>(`/career-sources${status ? `?status=${status}` : ''}`),
  })

export const useCoverage = () => useQuery({ queryKey: ['coverage'], queryFn: () => api.get<Coverage>('/career-sources/coverage') })

export const useResolvePortals = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (force: boolean) => api.post<{ runId: number }>(`/career-sources/resolve?force=${force}`),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['pipeline-runs'] }),
  })
}

export const useApproveSource = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, scrapeStrategy }: { id: number; scrapeStrategy?: ScrapeStrategy }) =>
      api.post<CareerSource>(`/career-sources/${id}/approve`, scrapeStrategy ? { scrapeStrategy } : undefined),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['career-sources'] })
      qc.invalidateQueries({ queryKey: ['coverage'] })
    },
  })
}

export const useRejectSource = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (id: number) => api.post<CareerSource>(`/career-sources/${id}/reject`),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['career-sources'] })
      qc.invalidateQueries({ queryKey: ['coverage'] })
    },
  })
}

export const useStartScrape = () => useMutation({ mutationFn: () => api.post<{ runId: number }>('/scrape') })

// --- pipeline runs -----------------------------------------------------------------------------------------

export const usePipelineRuns = () =>
  useQuery({
    queryKey: ['pipeline-runs'],
    queryFn: () => api.get<PipelineRun[]>('/pipeline-runs'),
    refetchInterval: 5000,
  })

// --- jobs --------------------------------------------------------------------------------------------------

export const useJobs = (opts: { roleFilter?: boolean; userYoe?: number } = {}) => {
  const params = new URLSearchParams()
  if (opts.roleFilter !== undefined) params.set('roleFilter', String(opts.roleFilter))
  if (opts.userYoe !== undefined) params.set('userYoe', String(opts.userYoe))
  const qs = params.toString()
  return useQuery({
    queryKey: ['jobs', opts.roleFilter ?? true, opts.userYoe ?? null],
    queryFn: () => api.get<JobSummary[]>(`/jobs${qs ? `?${qs}` : ''}`),
  })
}

export const useJob = (id: number | undefined) =>
  useQuery({
    queryKey: ['job', id],
    queryFn: () => api.get<JobDetail>(`/jobs/${id}`),
    refetchInterval: (query) => query.state.data?.extractionStatus === 'PENDING' ? 3000 : false,
    enabled: id !== undefined,
  })

/** Hides a job from the caller's own feed — never touches the job itself, so re-fetching /jobs after this just
 *  omits it (the backend excludes dismissed jobs server-side). */
export const useDismissJob = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (jobId: number) => api.post<void>(`/jobs/${jobId}/dismiss`),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['jobs'] }),
  })
}

/** "Paste a job link" — fetches and extracts a preview (nothing persisted) so a bad title guess can be fixed
 *  before it's submitted as a real job via useCreateJob. */
export const useFetchJobUrlPreview = () =>
  useMutation({ mutationFn: (url: string) => api.post<JobUrlPreview>('/jobs/fetch-preview', { url }) })

/** Creates the job and (if it's genuinely new) triggers skill extraction + fit scoring synchronously — the
 *  returned JobDetail already has skills, not just the bare title/JD. */
export const useCreateJob = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: CreateJobRequest) => api.post<JobDetail>('/jobs', body),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['jobs'] }),
  })
}

// --- profile / skills ----------------------------------------------------------------------------------------

export const useMe = () => useQuery({ queryKey: ['me'], queryFn: () => api.get<UserProfile>('/profile/me') })

export const useUpdateMe = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: { name: string; totalYoe?: number | null; targetRoles?: string[]; targetLocations?: string[] }) =>
      api.put<UserProfile>('/profile/me', body),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['me'] }),
  })
}

export const useUserSkills = () =>
  useQuery({ queryKey: ['user-skills'], queryFn: () => api.get<UserSkillView[]>('/profile/me/skills') })

export const useConfirmSkill = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ skillId, proficiency, years }: { skillId: number; proficiency: number; years?: number }) =>
      api.put<UserSkillView>(`/profile/me/skills/${skillId}`, { proficiency, years }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['user-skills'] }),
  })
}

// --- resume --------------------------------------------------------------------------------------------------

export const useResume = () =>
  useQuery({ queryKey: ['resume'], queryFn: () => api.get<ResumeMasterView>('/profile/me/resume'), retry: false })

export const useUploadResume = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (file: File) => {
      const form = new FormData()
      form.set('file', file)
      return api.postForm<ResumeMasterView>('/profile/me/resume', form)
    },
    onSuccess: () => {
      return Promise.all([
        qc.invalidateQueries({ queryKey: ['resume'] }),
        qc.invalidateQueries({ queryKey: ['user-skills'] }),
      ])
    },
  })
}

// --- matching / skill gap --------------------------------------------------------------------------------

export const useMatches = () => useQuery({ queryKey: ['matches'], queryFn: () => api.get<MatchView[]>('/matches') })

export const useMatch = (jobId: number | undefined) =>
  useQuery({
    queryKey: ['match', jobId],
    queryFn: () => api.get<MatchView>(`/matches/${jobId}`),
    enabled: jobId !== undefined,
    retry: false,
  })

export const useRecomputeMatches = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: () => api.post<{ jobsScored: number }>('/matches/recompute'),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['matches'] }),
  })
}

export const useSkillGap = () =>
  useQuery({ queryKey: ['skill-gap'], queryFn: () => api.get<SkillGapEntry[]>('/skill-gap') })

// --- ATS scans / tailoring -------------------------------------------------------------------------------

export const useAtsHistory = (jobId: number | undefined) =>
  useQuery({
    queryKey: ['ats-history', jobId],
    queryFn: () => api.get<ScanView[]>(`/jobs/${jobId}/ats-scan`),
    enabled: jobId !== undefined,
  })

export const useAtsDelta = (jobId: number | undefined) =>
  useQuery({
    queryKey: ['ats-delta', jobId],
    queryFn: () => api.get<AtsDeltaView>(`/jobs/${jobId}/ats-delta`),
    enabled: jobId !== undefined,
    retry: false,
  })

export const useScanMaster = (jobId: number | undefined) => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: () => api.post<ScanView>(`/jobs/${jobId}/ats-scan`),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['ats-history', jobId] })
      qc.invalidateQueries({ queryKey: ['ats-delta', jobId] })
    },
  })
}

export const useScanVariant = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (variantId: number) => api.post<ScanView>(`/resume/variants/${variantId}/ats-scan`),
    onSuccess: (scan) => {
      qc.invalidateQueries({ queryKey: ['ats-history', scan.jobId] })
      qc.invalidateQueries({ queryKey: ['ats-delta', scan.jobId] })
    },
  })
}

export const useRequestTailoring = (jobId: number | undefined) =>
  useMutation({ mutationFn: () => api.post<ResumeVariantView>(`/jobs/${jobId}/tailor`) })

export const useVariant = (variantId: number | undefined, opts: { poll?: boolean } = {}) =>
  useQuery({
    queryKey: ['variant', variantId],
    queryFn: () => api.get<ResumeVariantView>(`/resume/variants/${variantId}`),
    enabled: variantId !== undefined,
    refetchInterval: (query) => opts.poll && (!query.state.data || query.state.data.claimGuardStatus === 'PENDING')
      ? 3000 : false,
  })

export const useDownloadVariant = (variantId: number | undefined) =>
  useMutation({ mutationFn: () => api.get<{ url: string }>(`/resume/variants/${variantId}/download`) })

// --- applications ----------------------------------------------------------------------------------------

export const useApplications = (status?: ApplicationStatus) =>
  useQuery({
    queryKey: ['applications', status ?? 'ALL'],
    queryFn: () => api.get<ApplicationView[]>(`/applications${status ? `?status=${status}` : ''}`),
  })

export const useUpsertApplication = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ jobId, status, notes, variantId }: { jobId: number; status: ApplicationStatus; notes?: string; variantId?: number }) =>
      api.put<ApplicationView>(`/jobs/${jobId}/application`, { status, notes, variantId }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['applications'] }),
  })
}
