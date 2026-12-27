/** "Reopen for correction": what the server tells the pages about reopened steps. */

import type { Corrigendum } from './corrigenda';

export type CorrectionStepName =
  'ASSIGNMENT' | 'TECH_SPEC' | 'BID_DOCS' | 'EMD' | 'PRICING' | 'DOC_CHECK' | 'SUBMISSION' | 'OUTCOME';

export type CorrectionState = 'CORRECTING' | 'CHECKING' | 'RECHECK' | 'QUEUED';

export interface CorrectionInfo {
  id: number;
  step: CorrectionStepName;
  label: string;
  status: 'OPEN' | 'CHECKING' | 'RETURNED' | 'DONE' | 'CANCELLED';
  reason: string | null;
  reopenedBy?: string;
  reopenedRole?: string;
  reopenedAt?: string | null;
  afterFiling?: boolean;
  filesChanged?: boolean;
  changes: string[];
  submittedBy?: string | null;
  submittedAt?: string | null;
  reviewedBy?: string | null;
  reviewedRole?: string | null;
  reviewComment?: string | null;
  reviewedAt?: string | null;
  closedBy?: string | null;
  closedAt?: string | null;
  rechecks: Array<{ label: string; status: 'OPEN' | 'STILL_CORRECT' | 'UPDATED'; closedBy?: string | null; closedAt?: string | null }>;
  canCorrect?: boolean;
  canCheck?: boolean;
  canCancel?: boolean;
  /** Only for the person who corrects or checks the step. */
  values?: Record<string, unknown>;
}

export interface CorrectionStepView {
  step: CorrectionStepName;
  label: string;
  circle: number;
  finished: boolean;
  state: CorrectionState | null;
  canReopen: boolean;
  checkAgain: string[];
  checkedBy: string | null;
  correction?: CorrectionInfo;
  recheck?: {
    ids: number[];
    because: CorrectionInfo[];
    canConfirm: boolean;
    canUpdate: boolean;
    waitsForOthers: boolean;
    /** The corrigenda for which the tender was reopened from step 1. */
    corrigenda: Corrigendum[];
    /** After a reopen from step 1: the earlier step that has to be finished first. */
    waitsFor: string | null;
  };
}

export interface CorrectionsView {
  success: boolean;
  steps: CorrectionStepView[];
  history: CorrectionInfo[];
  dueAt: string | null;
  filed: boolean;
  submissionLock: string | null;
}

/** A correction waiting for a check, as listed in the Approvals Center. */
export interface WaitingCorrection extends CorrectionInfo {
  tenderId: string;
  tenderTitle?: string;
  tenderRefNo?: string;
  tenderAuthority?: string;
  dueAt?: string | null;
}

const CIRCLE_OF_STEP: Record<CorrectionStepName, number> = {
  ASSIGNMENT: 1, TECH_SPEC: 2, BID_DOCS: 3, EMD: 4, PRICING: 5, DOC_CHECK: 5, SUBMISSION: 6, OUTCOME: 7
};

const ORANGE = '#f97316';
const AMBER = '#eab308';

export const CORRECTION_LOOK: Record<CorrectionState, { label: string; color: string }> = {
  CORRECTING: { label: 'Being corrected', color: ORANGE },
  CHECKING: { label: 'Being checked', color: ORANGE },
  RECHECK: { label: 'Check again', color: AMBER },
  QUEUED: { label: 'Check later', color: '#a8a29e' }
};

/** The marks of tenders.correction_steps ("EMD:CORRECTING,PRICING:RECHECK") by circle number. */
export function correctionCircles(tender: { correction_steps?: string | null } | null | undefined): Map<number, CorrectionState> {
  const circles = new Map<number, CorrectionState>();
  for (const mark of (tender?.correction_steps || '').split(',')) {
    const [step, state] = mark.split(':') as [CorrectionStepName, CorrectionState];
    const circle = CIRCLE_OF_STEP[step];
    if (!circle || !CORRECTION_LOOK[state]) continue;
    // Step 5 has two tracks: being corrected is shown before "check again", and that before "check later".
    const shown = circles.get(circle);
    if (!shown || shown === 'QUEUED' || (shown === 'RECHECK' && state !== 'QUEUED')) circles.set(circle, state);
  }
  return circles;
}

/** MIS has to check the documents again, or the executive prepares them again while they are with MIS. */
export function isDocumentCheckReopened(tender: { correction_steps?: string | null; verification_status?: string | null }): boolean {
  const steps = tender.correction_steps || '';
  return steps.includes('DOC_CHECK:') || (steps.includes('BID_DOCS:') && tender.verification_status === 'Pending');
}

/** "5 days 3 hours", or "" when the due date is unknown or has passed. */
export function timeLeft(dueAt: string | null | undefined): string {
  if (!dueAt) return '';
  const minutes = Math.floor((new Date(dueAt).getTime() - Date.now()) / 60000);
  if (!Number.isFinite(minutes) || minutes <= 0) return '';
  const days = Math.floor(minutes / 1440);
  const hours = Math.floor((minutes % 1440) / 60);
  const part = (n: number, unit: string) => `${n} ${unit}${n === 1 ? '' : 's'}`;
  if (days > 0) return hours > 0 ? `${part(days, 'day')} ${part(hours, 'hour')}` : part(days, 'day');
  return hours > 0 ? `${part(hours, 'hour')} ${part(minutes % 60, 'minute')}` : part(minutes, 'minute');
}

export function formatWhen(value?: string | null): string {
  if (!value) return '';
  const d = new Date(value);
  if (isNaN(d.getTime())) return value;
  return d.toLocaleString('en-IN', { day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
}
