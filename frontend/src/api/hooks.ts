import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './client'
import type {
  ApplicationStatus,
  ApplicationView,
  AtsDeltaView,
  CareerSource,
  Company,
  Coverage,
  ImportResult,
  JobDetail,
  JobSummary,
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
    enabled: id !== undefined,
  })

// --- profile / skills ----------------------------------------------------------------------------------------

export const useProfiles = () => useQuery({ queryKey: ['profiles'], queryFn: () => api.get<UserProfile[]>('/profile') })

export const useUpsertProfile = () => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: { name: string; email: string; totalYoe?: number | null; targetRoles?: string[]; targetLocations?: string[] }) =>
      api.post<UserProfile>('/profile', body),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['profiles'] }),
  })
}

export const useUserSkills = (userId: number | undefined) =>
  useQuery({
    queryKey: ['user-skills', userId],
    queryFn: () => api.get<UserSkillView[]>(`/profile/${userId}/skills`),
    enabled: userId !== undefined,
  })

export const useConfirmSkill = (userId: number | undefined) => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ skillId, proficiency, years }: { skillId: number; proficiency: number; years?: number }) =>
      api.put<UserSkillView>(`/profile/${userId}/skills/${skillId}`, { proficiency, years }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['user-skills', userId] }),
  })
}

// --- resume --------------------------------------------------------------------------------------------------

export const useResume = (userId: number | undefined) =>
  useQuery({
    queryKey: ['resume', userId],
    queryFn: () => api.get<ResumeMasterView>(`/profile/${userId}/resume`),
    enabled: userId !== undefined,
    retry: false,
  })

export const useUploadResume = (userId: number | undefined) => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (file: File) => {
      const form = new FormData()
      form.set('file', file)
      return api.postForm<ResumeMasterView>(`/profile/${userId}/resume`, form)
    },
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['resume', userId] })
      qc.invalidateQueries({ queryKey: ['user-skills', userId] })
    },
  })
}

// --- matching / skill gap --------------------------------------------------------------------------------

export const useMatches = (userId: number | undefined) =>
  useQuery({
    queryKey: ['matches', userId],
    queryFn: () => api.get<MatchView[]>(`/matches?userId=${userId}`),
    enabled: userId !== undefined,
  })

export const useMatch = (jobId: number | undefined, userId: number | undefined) =>
  useQuery({
    queryKey: ['match', jobId, userId],
    queryFn: () => api.get<MatchView>(`/matches/${jobId}?userId=${userId}`),
    enabled: jobId !== undefined && userId !== undefined,
    retry: false,
  })

export const useRecomputeMatches = (userId: number | undefined) => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: () => api.post<{ jobsScored: number }>(`/matches/recompute?userId=${userId}`),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['matches', userId] }),
  })
}

export const useSkillGap = (userId: number | undefined) =>
  useQuery({
    queryKey: ['skill-gap', userId],
    queryFn: () => api.get<SkillGapEntry[]>(`/skill-gap?userId=${userId}`),
    enabled: userId !== undefined,
  })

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
    mutationFn: (userId: number) => api.post<ScanView>(`/jobs/${jobId}/ats-scan?userId=${userId}`),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['ats-history', jobId] })
      qc.invalidateQueries({ queryKey: ['ats-delta', jobId] })
    },
  })
}

export const useScanVariant = (jobId: number | undefined) => {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (variantId: number) => api.post<ScanView>(`/resume/variants/${variantId}/ats-scan`),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['ats-history', jobId] })
      qc.invalidateQueries({ queryKey: ['ats-delta', jobId] })
    },
  })
}

export const useRequestTailoring = (jobId: number | undefined) =>
  useMutation({ mutationFn: (userId: number) => api.post<ResumeVariantView>(`/jobs/${jobId}/tailor?userId=${userId}`) })

export const useVariant = (variantId: number | undefined, opts: { poll?: boolean } = {}) =>
  useQuery({
    queryKey: ['variant', variantId],
    queryFn: () => api.get<ResumeVariantView>(`/resume/variants/${variantId}`),
    enabled: variantId !== undefined,
    refetchInterval: opts.poll ? 3000 : false,
  })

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
