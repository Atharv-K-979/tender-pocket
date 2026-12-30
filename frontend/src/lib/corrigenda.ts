/** Corrigenda of a tender: what the server tells the pages. */

export interface Corrigendum {
  id: number;
  source: 'GEM' | 'MANUAL';
  /** "yyyy-MM-dd HH:mm:ss" in India time, as the portal shows it. */
  publishedAt: string;
  changes: string[];
  /** The stored document, or else its address on the portal when it could not be downloaded yet. */
  document: string | null;
  documentUrl: string | null;
  addedBy: string | null;
  foundAt: string | null;
  /** EARLIER: published before the tender started, so it is only listed. */
  status: 'WAITING' | 'REOPENED' | 'CONTINUED' | 'EARLIER';
  decidedBy: string | null;
  decidedRole: string | null;
  decidedAt: string | null;
  /** The steps checked again after "Reopen from step 1", listed with the newest corrigendum of that decision. */
  checks?: Array<{ label: string; status: 'OPEN' | 'STILL_CORRECT' | 'UPDATED'; closedBy: string | null; closedAt: string | null }>;
}

/** Another team asked to reopen the tender from step 1. */
export interface CorrigendumRequest {
  id: number;
  reason: string;
  requestedBy: string;
  requestedRole: string | null;
  requestedAt: string | null;
}

export interface CorrigendaView {
  success: boolean;
  corrigenda: Corrigendum[];
  /** A corrigendum waits for MIS Team or Admin. */
  waiting: boolean;
  request: CorrigendumRequest | null;
  canDecide: boolean;
  whyNotReopen: string | null;
  canReopenLater: boolean;
  canRequest: boolean;
  canAdd: boolean;
  dueAt: string | null;
  filed: boolean;
  bidQuantity: number | null;
  lastCheckedAt: string | null;
}

/** A tender whose corrigendum waits for a decision, as listed in the Approvals Center. */
export interface WaitingCorrigendum {
  tenderId: string;
  tenderTitle?: string;
  tenderRefNo?: string;
  tenderAuthority?: string;
  executive?: string;
  dueAt: string | null;
  filed: boolean;
  corrigenda: Corrigendum[];
  request: CorrigendumRequest | null;
  whyNotReopen: string | null;
}

/** The newest corrigendum somebody is or was asked about. */
export function newestAsked(newestFirst: Corrigendum[]): Corrigendum | undefined {
  return newestFirst.find(c => c.status !== 'EARLIER');
}

const NOBODY = ['', 'unassigned', 'not assigned', 'n/a', 'none', 'null', '-'];
const CLOSED = ['not participating', 'non_participating', 'missed opportunity', 'won', 'awarded', 'lost', 'not awarded'];
type MarkedTender = { status?: string | null; mis_executive?: string | null; due_date?: string | null; corrigendum_state?: string | null; corrigendum_remark?: string | null };

/** The corrigendum mark of a tender in the lists. A skipped tender shows none until it is brought back. */
export function corrigendumMark(tender: MarkedTender): 'WAITING' | 'RECEIVED' | null {
  const status = (tender.status || '').trim().toLowerCase();
  if (status === 'skipped') return null;
  if (tender.corrigendum_state !== 'WAITING') return tender.corrigendum_remark === 'Yes' ? 'RECEIVED' : null;
  // Nobody is asked any more after the result, or when the tender ended without anybody working on it.
  const m = /^(\d{4}-\d{2}-\d{2})(?:[ T](\d{2}:\d{2}))?/.exec(tender.due_date || '');
  const ended = m !== null && Date.parse(`${m[1]}T${m[2] || '23:59'}:00+05:30`) <= Date.now();
  const unassigned = NOBODY.includes((tender.mis_executive || '').trim().toLowerCase());
  return CLOSED.includes(status) || (unassigned && ended) ? 'RECEIVED' : 'WAITING';
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/** "2026-12-15 16:43:25" as "15 Dec 2026, 4:43 pm"; a corrigendum added by hand has only a day. */
export function formatPublished(value: string): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})(?:[ T](\d{2}):(\d{2})(?::(\d{2}))?)?/.exec(value || '');
  if (!m) return value || '';
  const day = `${Number(m[3])} ${MONTHS[Number(m[2]) - 1]} ${m[1]}`;
  if (!m[4] || `${m[4]}${m[5]}${m[6] || '00'}` === '000000') return day;
  const hour = Number(m[4]);
  return `${day}, ${hour % 12 || 12}:${m[5]} ${hour < 12 ? 'am' : 'pm'}`;
}
