'use client';

import React, { useEffect, useRef, useState } from 'react';
import { ChevronRight, FileText, FileWarning, Loader2, Plus, RotateCcw, Send, X } from 'lucide-react';
import { formatWhen, timeLeft } from '@/lib/corrections';
import { formatPublished, newestAsked, type CorrigendaView, type Corrigendum, type CorrigendumRequest, type WaitingCorrigendum } from '@/lib/corrigenda';

/**
 * A corrigendum on the tender page: the popup in which MIS Team or Admin must choose "Reopen from step 1" or
 * "Continue without change", the banner and request of the other teams, and the Corrigendum section with the
 * history. The server decides who may do what; this only shows it.
 */

type FetchWithAuth = (url: string, options?: RequestInit) => Promise<Response>;
type ShowToast = (message: string, type: 'success' | 'error') => void;

const AMBER = '#f59e0b';
const buttonStyle: React.CSSProperties = { display: 'inline-flex', alignItems: 'center', justifyContent: 'center', gap: '6px', fontSize: '12.5px', padding: '9px 16px', fontWeight: 600 };
const smallButtonStyle: React.CSSProperties = { ...buttonStyle, fontSize: '12px', padding: '7px 12px', flex: '1 1 auto', whiteSpace: 'nowrap' };
const inputStyle: React.CSSProperties = {
  padding: '8px 10px', borderRadius: '6px', border: '1px solid var(--border-color)', background: 'var(--bg-app)',
  color: 'var(--text-primary)', fontSize: '12.5px', outline: 'none', width: '100%', fontFamily: 'inherit'
};
const labelStyle: React.CSSProperties = { fontSize: '11px', fontWeight: 700, color: 'var(--text-muted)', marginBottom: '4px', display: 'block' };

/** Sends one corrigendum action; true when it was done. */
function useSend(fetchWithAuth: FetchWithAuth, showToast: ShowToast, onChanged: () => void) {
  const [busy, setBusy] = useState<string | null>(null);
  const send = async (name: string, tenderId: string, path: string, body: FormData | Record<string, unknown>): Promise<boolean> => {
    if (busy) return false;
    setBusy(name);
    try {
      const form = body instanceof FormData;
      const res = await fetchWithAuth(`/api/tenders/${encodeURIComponent(tenderId)}/corrigenda${path}`, {
        method: 'POST',
        headers: form ? undefined : { 'Content-Type': 'application/json' },
        body: form ? body : JSON.stringify(body)
      });
      const data = await res.json().catch(() => ({}));
      const ok = res.ok && Boolean(data.success);
      showToast(ok ? data.message || 'Done.' : data.error || 'The action could not be completed.', ok ? 'success' : 'error');
      return ok;
    } catch {
      showToast('Error communicating with server.', 'error');
      return false;
    } finally {
      setBusy(null);
      onChanged();
    }
  };
  return { busy, send };
}

function DocumentLink({ item, getDocUrl }: { item: Corrigendum; getDocUrl: (path: string) => string }) {
  const url = item.document ? getDocUrl(item.document) : item.documentUrl;
  if (!url) return null;
  return (
    <a href={url} target="_blank" rel="noreferrer" style={{ display: 'inline-flex', alignItems: 'center', gap: '5px', fontSize: '12px', fontWeight: 600, color: '#3b82f6', textDecoration: 'none', marginTop: '4px' }}>
      <FileText size={13} /> {item.document ? 'Open corrigendum document' : 'Open on GeM (not downloaded yet)'}
    </a>
  );
}

/** What each corrigendum changed, newest first. */
export function CorrigendumEntries({ items, getDocUrl }: { items: Corrigendum[]; getDocUrl: (path: string) => string }) {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
      {items.map(item => (
        <div key={item.id} style={{ border: '1px solid var(--border-color)', borderRadius: '8px', padding: '10px 14px' }}>
          <div style={{ fontSize: '11.5px', fontWeight: 700, color: 'var(--text-muted)' }}>
            {formatPublished(item.publishedAt)}{item.source === 'MANUAL' ? ` · added by ${item.addedBy}` : ' · from GeM'}
          </div>
          <ul style={{ margin: '4px 0 0', paddingLeft: '18px', fontSize: '12.5px', color: 'var(--text-primary)', lineHeight: 1.6 }}>
            {item.changes.map((change, i) => <li key={i} style={{ overflowWrap: 'anywhere' }}>{change}</li>)}
          </ul>
          <DocumentLink item={item} getDocUrl={getDocUrl} />
        </div>
      ))}
    </div>
  );
}

function RequestNote({ request }: { request: CorrigendumRequest }) {
  return (
    <div style={{ border: '1px solid rgba(59, 130, 246, 0.35)', background: 'rgba(59, 130, 246, 0.08)', borderRadius: '8px', padding: '10px 14px', fontSize: '12.5px', color: 'var(--text-primary)', lineHeight: 1.6, overflowWrap: 'anywhere' }}>
      <strong>{request.requestedBy}</strong>{request.requestedRole ? ` (${request.requestedRole})` : ''} asks to reopen this tender: <em>{request.reason}</em>
    </div>
  );
}

/** The two choices. Reopening is off, with the reason (small: as a tooltip), once the end date has passed. */
function DecisionButtons({ busy, whyNotReopen, onDecide, small = false }: {
  busy: string | null; whyNotReopen: string | null; onDecide: (decision: 'REOPEN' | 'CONTINUE') => void; small?: boolean;
}) {
  const style: React.CSSProperties = small ? smallButtonStyle : { ...buttonStyle, flex: '1 1 200px' };
  return (
    <>
      {whyNotReopen && !small && <div style={{ fontSize: '12px', color: '#f97316' }}>{whyNotReopen}</div>}
      <div style={{ display: 'flex', gap: small ? '8px' : '10px', flexWrap: 'wrap' }}>
        <button
          type="button" className="btn btn-primary" disabled={busy !== null || Boolean(whyNotReopen)} onClick={() => onDecide('REOPEN')}
          title={small ? whyNotReopen || undefined : undefined}
          style={{ ...style, background: '#f97316', borderColor: '#f97316', opacity: whyNotReopen ? 0.5 : 1 }}
        >
          {busy === 'REOPEN' ? <Loader2 size={14} className="animate-spin" /> : <RotateCcw size={14} />} Reopen from step 1
        </button>
        <button type="button" className="btn btn-secondary" disabled={busy !== null} onClick={() => onDecide('CONTINUE')} style={style}>
          {busy === 'CONTINUE' ? <Loader2 size={14} className="animate-spin" /> : <ChevronRight size={14} />} Continue without change
        </button>
      </div>
    </>
  );
}

interface Props {
  tenderId: string;
  view: CorrigendaView | null;
  fetchWithAuth: FetchWithAuth;
  showToast: ShowToast;
  getDocUrl: (path: string) => string;
  /** Called after anything changed: the page reloads the tender, its corrections and its corrigenda. */
  onChanged: () => void;
}

/**
 * The popup, and the small box at the top of the page once it is closed: how many corrigenda arrived and the
 * choices; a click on it opens the popup again. For MIS Team and Admin, who may decide later, the popup also
 * opens the next time the tender is opened. The other teams see it once per corrigendum.
 */
export function CorrigendumAlert({ tenderId, view, fetchWithAuth, showToast, getDocUrl, onChanged, username }: Props & { username?: string }) {
  const { busy, send } = useSend(fetchWithAuth, showToast, onChanged);
  // Closed or opened again by hand: holds until another corrigendum arrives.
  const [byHand, setByHand] = useState<{ ids: string; open: boolean } | null>(null);
  const [asking, setAsking] = useState(false);
  const [reason, setReason] = useState('');
  const dialogRef = useRef<HTMLDivElement>(null);

  const waiting = view ? view.corrigenda.filter(c => c.status === 'WAITING') : [];
  // A request made after "Continue without change" is about the newest corrigendum.
  const asked = view?.request ? newestAsked(view.corrigenda) : undefined;
  const shown = waiting.length > 0 ? waiting : asked ? [asked] : [];
  const seenKey = `corrigendum-seen:${username || ''}:${tenderId}`;
  const seenValue = waiting.map(c => c.id).join(',');
  const decides = Boolean(view?.canDecide);
  const alreadySeen = typeof window !== 'undefined' && localStorage.getItem(seenKey) === seenValue;
  const open = byHand?.ids === seenValue ? byHand.open : decides || (Boolean(view?.waiting) && !alreadySeen);

  useEffect(() => {
    if (open && !dialogRef.current?.contains(document.activeElement)) dialogRef.current?.focus();
  }, [open]);

  if (!view || (!view.waiting && !view.request)) return null;

  const openAgain = () => setByHand({ ids: seenValue, open: true });
  const close = () => {
    // Only for the other teams: for MIS Team and Admin it is closed for this visit.
    if (!decides) {
      try { localStorage.setItem(seenKey, seenValue); } catch { /* shown again next time */ }
    }
    setByHand({ ids: seenValue, open: false });
  };
  const decide = (decision: 'REOPEN' | 'CONTINUE') =>
    send(decision, tenderId, '/decide', { decision, ids: shown.map(c => c.id) });
  const ask = async () => {
    if (!reason.trim()) {
      showToast('Please write why the tender should be reopened.', 'error');
      return;
    }
    if (await send('REQUEST', tenderId, '/request', { reason: reason.trim() })) {
      setAsking(false);
      setReason('');
      close();
    }
  };

  const left = timeLeft(view.dueAt);
  const askForm = view.canRequest && (asking ? (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
      <label>
        <span style={labelStyle}>Why should it be reopened? (required)</span>
        <input
          type="text" autoFocus value={reason} maxLength={1000} style={inputStyle} placeholder="e.g. The warranty changed from 2 to 3 years"
          onChange={e => setReason(e.target.value)} onKeyDown={e => { if (e.key === 'Enter') { e.preventDefault(); ask(); } }}
        />
      </label>
      <button type="button" className="btn btn-primary" disabled={busy !== null} onClick={ask} style={{ ...buttonStyle, alignSelf: 'flex-start' }}>
        {busy === 'REQUEST' ? <Loader2 size={14} className="animate-spin" /> : <Send size={14} />} Send request
      </button>
    </div>
  ) : (
    <button type="button" className="btn btn-primary" onClick={() => setAsking(true)} style={{ ...buttonStyle, alignSelf: 'flex-start', background: '#f97316', borderColor: '#f97316' }}>
      <RotateCcw size={14} /> Request reopen from step 1
    </button>
  ));

  const onlyRequest = waiting.length === 0;
  const title = onlyRequest ? 'A team asks to reopen this tender'
    : waiting.length === 1 ? 'A corrigendum arrived for this tender' : `${waiting.length} corrigenda arrived for this tender`;

  return (
    <>
      {!open && (
        <div
          onClick={openAgain}
          style={{ border: `1px solid ${AMBER}73`, background: `${AMBER}12`, borderRadius: '12px', padding: '10px 14px', display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: '10px 16px', cursor: 'pointer' }}
        >
          {/* The keyboard's way to the popup: its click reaches the box. */}
          <button
            type="button" aria-haspopup="dialog"
            style={{ flex: '1 1 240px', display: 'flex', alignItems: 'center', gap: '10px', padding: 0, border: 'none', background: 'none', textAlign: 'left', fontFamily: 'inherit', cursor: 'pointer' }}
          >
            <FileWarning size={18} color={AMBER} style={{ flexShrink: 0 }} />
            <span>
              <span style={{ display: 'block', fontSize: '13.5px', fontWeight: 700, color: 'var(--text-primary)' }}>
                {onlyRequest ? title : `${waiting.length} ${waiting.length === 1 ? 'corrigendum' : 'corrigenda'} arrived for this tender`}
              </span>
              <span style={{ fontSize: '12px', color: 'var(--text-secondary)' }}>
                {!decides && 'Waiting for MIS Team or Admin. '}<span style={{ textDecoration: 'underline' }}>Click to see more info</span>
              </span>
            </span>
          </button>
          <div onClick={e => e.stopPropagation()} style={{ cursor: 'default' }}>
            {decides ? <DecisionButtons small busy={busy} whyNotReopen={view.whyNotReopen} onDecide={decide} /> : view.canRequest && (
              <button
                type="button" className="btn btn-primary" onClick={() => { setAsking(true); openAgain(); }}
                style={{ ...smallButtonStyle, background: '#f97316', borderColor: '#f97316' }}
              >
                <RotateCcw size={14} /> Request reopen from step 1
              </button>
            )}
          </div>
        </div>
      )}

      {open && (
        <div className="modal-backdrop" style={{ zIndex: 1200 }}>
          <div
            ref={dialogRef} tabIndex={-1} role="dialog" aria-modal="true" aria-labelledby="corrigendum-title" className="modal-content"
            style={{ maxWidth: '620px', width: '94%', maxHeight: '90vh', display: 'flex', flexDirection: 'column', outline: 'none' }}
            onKeyDown={e => { if (e.key === 'Escape') close(); }}
          >
            <header className="modal-header">
              <h3 id="corrigendum-title" className="modal-title" style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
                <FileWarning size={18} color={AMBER} /> {title}
              </h3>
              <button
                type="button" className="modal-close" onClick={close} style={{ flexShrink: 0 }}
                aria-label="Close" title={decides ? 'Close: decide later from the top of the page' : 'Close'}
              >
                <X size={20} />
              </button>
            </header>
            <div style={{ padding: '18px 20px', overflowY: 'auto', display: 'flex', flexDirection: 'column', gap: '12px' }}>
              {view.request && <RequestNote request={view.request} />}
              <CorrigendumEntries items={shown} getDocUrl={getDocUrl} />
              <div style={{ fontSize: '12.5px', color: 'var(--text-secondary)', lineHeight: 1.6 }}>
                {left && <div>Time left to the end date: <strong>{left}</strong></div>}
                {decides ? (
                  <>
                    <div><strong>Reopen from step 1:</strong> every finished step is checked again, in order. Everything the teams entered stays filled in.</div>
                    <div><strong>Continue without change:</strong> the work goes on as it is.</div>
                  </>
                ) : (
                  <div>MIS Team or Admin decide whether the tender is reopened from step 1. Everything entered so far stays filled in.</div>
                )}
                {!onlyRequest && <div>Final submission is locked until {decides ? 'you choose' : 'they choose'}.</div>}
                {view.filed && <div style={{ color: '#f97316', fontWeight: 600 }}>This bid is already submitted. If it is reopened, it has to be revised on the portal too.</div>}
              </div>
            </div>
            <footer style={{ padding: '14px 20px', borderTop: '1px solid var(--border-color)', display: 'flex', flexDirection: 'column', gap: '10px' }}>
              {decides ? <DecisionButtons busy={busy} whyNotReopen={view.whyNotReopen} onDecide={decide} /> : (
                <div style={{ display: 'flex', gap: '10px', flexWrap: 'wrap', alignItems: 'flex-end', justifyContent: 'space-between' }}>
                  <div style={{ flex: asking ? '1 1 320px' : undefined }}>{askForm}</div>
                  <button type="button" className="btn btn-secondary" style={buttonStyle} onClick={close}>Close</button>
                </div>
              )}
            </footer>
          </div>
        </div>
      )}
    </>
  );
}

const STATUS: Record<Corrigendum['status'], { label: string; color: string }> = {
  WAITING: { label: 'Waiting for a decision', color: AMBER },
  REOPENED: { label: 'Reopened from step 1', color: '#f97316' },
  CONTINUED: { label: 'Continued without change', color: '#10b981' },
  EARLIER: { label: 'Published before this tender started', color: '#94a3b8' }
};

/** The Corrigendum section: every corrigendum, newest first, with what was decided and checked. */
export function CorrigendumSection({ tenderId, view, fetchWithAuth, showToast, getDocUrl, onChanged }: Props) {
  const { busy, send } = useSend(fetchWithAuth, showToast, onChanged);
  const [adding, setAdding] = useState(false);
  if (!view || (view.corrigenda.length === 0 && !view.canAdd)) return null;

  return (
    <div id="corrigendum-section" style={{ background: 'var(--bg-card)', border: '1px solid var(--border-color)', borderRadius: '12px', padding: '24px', display: 'flex', flexDirection: 'column', gap: '14px' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '10px' }}>
        <h3 style={{ margin: 0, fontSize: '15px', fontWeight: 700, color: 'var(--text-primary)', display: 'flex', alignItems: 'center', gap: '8px' }}>
          <FileWarning size={18} style={{ color: AMBER }} /> Corrigendum{view.corrigenda.length > 0 ? ` (${view.corrigenda.length})` : ''}
        </h3>
        <div style={{ display: 'flex', alignItems: 'center', gap: '10px', flexWrap: 'wrap' }}>
          {view.lastCheckedAt && <span style={{ fontSize: '11.5px', color: 'var(--text-muted)' }}>Last checked on GeM: {formatWhen(view.lastCheckedAt)}</span>}
          {view.canAdd && !adding && (
            <button type="button" className="btn btn-secondary" style={{ ...buttonStyle, fontSize: '12px', padding: '7px 14px' }} onClick={() => setAdding(true)}>
              <Plus size={13} /> Add corrigendum
            </button>
          )}
        </div>
      </div>

      {adding && <AddForm busy={busy !== null} onClose={() => setAdding(false)} onAdd={async form => { if (await send('ADD', tenderId, '', form)) setAdding(false); }} />}

      {view.corrigenda.length === 0 && !adding && (
        <div style={{ fontSize: '12.5px', color: 'var(--text-muted)' }}>No corrigendum for this tender.</div>
      )}

      {view.corrigenda.map(item => {
        const status = STATUS[item.status];
        return (
          <div key={item.id} style={{ border: '1px solid var(--border-color)', borderRadius: '8px', padding: '12px 16px', fontSize: '12.5px', color: 'var(--text-secondary)', lineHeight: 1.6 }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', flexWrap: 'wrap', gap: '8px' }}>
              <strong style={{ color: 'var(--text-primary)' }}>{formatPublished(item.publishedAt)}</strong>
              <span style={{ fontSize: '11px', fontWeight: 600, color: status.color, background: `${status.color}1a`, border: `1px solid ${status.color}4d`, padding: '1px 8px', borderRadius: '10px' }}>{status.label}</span>
            </div>
            <ul style={{ margin: '4px 0 0', paddingLeft: '18px', color: 'var(--text-primary)' }}>
              {item.changes.map((change, i) => <li key={i} style={{ overflowWrap: 'anywhere' }}>{change}</li>)}
            </ul>
            <DocumentLink item={item} getDocUrl={getDocUrl} />
            <div style={{ fontSize: '11.5px', color: 'var(--text-muted)', marginTop: '4px' }}>
              {item.source === 'MANUAL' ? `Added by ${item.addedBy}` : 'Found on GeM'}{item.foundAt ? ` on ${formatWhen(item.foundAt)}` : ''}
              {item.decidedBy ? ` · ${status.label.toLowerCase()} by ${item.decidedBy}${item.decidedAt ? ` on ${formatWhen(item.decidedAt)}` : ''}` : ''}
            </div>
            {(item.checks || []).length > 0 && (
              <div style={{ fontSize: '12px', marginTop: '6px', borderTop: '1px dashed var(--border-color)', paddingTop: '6px' }}>
                {item.checks!.map((check, i) => (
                  <div key={i}>
                    {check.label}: {check.status === 'OPEN' ? <span style={{ color: AMBER }}>to check again</span>
                      : `${check.status === 'STILL_CORRECT' ? 'still correct' : 'updated'}, ${check.closedBy}${check.closedAt ? `, ${formatWhen(check.closedAt)}` : ''}`}
                  </div>
                ))}
              </div>
            )}
          </div>
        );
      })}

      {view.canReopenLater && (
        <button
          type="button" className="btn btn-secondary" disabled={busy !== null}
          style={{ ...buttonStyle, alignSelf: 'flex-start', fontSize: '12px', padding: '7px 14px', color: '#f97316', borderColor: 'rgba(249, 115, 22, 0.45)' }}
          onClick={() => {
            if (window.confirm('Reopen this tender from step 1 after all? Every finished step is checked again; nothing that was entered is cleared.')) {
              send('REOPEN', tenderId, '/decide', { decision: 'REOPEN', ids: [newestAsked(view.corrigenda)!.id] });
            }
          }}
        >
          {busy === 'REOPEN' ? <Loader2 size={13} className="animate-spin" /> : <RotateCcw size={13} />} Reopen from step 1 after all
        </button>
      )}
    </div>
  );
}

/** A corrigendum typed in by MIS Team, for other portals or when GeM could not be read. */
function AddForm({ busy, onAdd, onClose }: { busy: boolean; onAdd: (form: FormData) => void; onClose: () => void }) {
  // Today in India.
  const [today] = useState(() => new Date(Date.now() + 5.5 * 3600 * 1000).toISOString().slice(0, 10));
  const [published, setPublished] = useState(today);
  const [endDate, setEndDate] = useState('');
  const [openingDate, setOpeningDate] = useState('');
  const [note, setNote] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const empty = !endDate && !openingDate && !note.trim() && !file;

  const add = () => {
    const form = new FormData();
    form.append('published', published);
    form.append('end_date', endDate);
    form.append('opening_date', openingDate);
    form.append('note', note.trim());
    if (file) form.append('file', file);
    onAdd(form);
  };

  return (
    <div style={{ border: `1px solid ${AMBER}73`, background: `${AMBER}0d`, borderRadius: '10px', padding: '14px 16px', display: 'flex', flexDirection: 'column', gap: '12px' }}>
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(190px, 1fr))', gap: '10px' }}>
        <label><span style={labelStyle}>Corrigendum date</span>
          <input type="date" value={published} max={today} onChange={e => setPublished(e.target.value)} style={inputStyle} /></label>
        <label><span style={labelStyle}>New end date and time (if changed)</span>
          <input type="datetime-local" value={endDate} onChange={e => setEndDate(e.target.value)} style={inputStyle} /></label>
        <label><span style={labelStyle}>New bid opening date and time (if changed)</span>
          <input type="datetime-local" value={openingDate} onChange={e => setOpeningDate(e.target.value)} style={inputStyle} /></label>
      </div>
      <label><span style={labelStyle}>What changed?</span>
        <textarea value={note} maxLength={1000} onChange={e => setNote(e.target.value)} placeholder="e.g. Warranty is 3 years instead of 2" style={{ ...inputStyle, minHeight: '58px', resize: 'vertical' }} /></label>
      <label><span style={labelStyle}>Corrigendum document (optional)</span>
        <input type="file" accept=".pdf,.doc,.docx,.xls,.xlsx,.jpg,.jpeg,.png,.zip" onChange={e => setFile(e.target.files?.[0] || null)} style={{ fontSize: '12px', color: 'var(--text-primary)', maxWidth: '100%' }} /></label>
      <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap', alignItems: 'center' }}>
        <button type="button" className="btn btn-primary" disabled={busy || empty} onClick={add} style={{ ...buttonStyle, fontSize: '12px', padding: '7px 14px' }}>
          {busy ? <Loader2 size={13} className="animate-spin" /> : <Plus size={13} />} Add
        </button>
        <button type="button" className="btn btn-secondary" disabled={busy} onClick={onClose} style={{ ...buttonStyle, fontSize: '12px', padding: '7px 14px' }}>Close</button>
        <span style={{ fontSize: '11.5px', color: 'var(--text-muted)' }}>A new end date is saved on the tender at once. Final submission is then locked until you choose to reopen or to continue.</span>
      </div>
    </div>
  );
}

/** One tender in the Approvals Center, queue "Corrigendum". */
export function CorrigendumCard({ item, fetchWithAuth, showToast, onChanged, getDocUrl }: {
  item: WaitingCorrigendum; fetchWithAuth: FetchWithAuth; showToast: ShowToast; onChanged: () => void; getDocUrl: (path: string) => string;
}) {
  const { busy, send } = useSend(fetchWithAuth, showToast, onChanged);
  const left = timeLeft(item.dueAt);
  return (
    <div style={{ background: 'var(--bg-card, rgba(15, 23, 42, 0.45))', border: '1px solid var(--border-color)', borderRadius: '8px', padding: '16px 18px', display: 'flex', flexDirection: 'column', gap: '10px' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', flexWrap: 'wrap', gap: '8px' }}>
        <div>
          <span style={{ fontSize: '11px', fontWeight: 600, color: AMBER, background: `${AMBER}1a`, border: `1px solid ${AMBER}4d`, padding: '2px 8px', borderRadius: '4px', display: 'inline-flex', alignItems: 'center', gap: '4px' }}>
            <FileWarning size={12} /> {item.request ? 'Corrigendum: reopen requested' : 'Corrigendum'}
          </span>
          <div style={{ fontSize: '15px', fontWeight: 700, color: 'var(--text-primary)', marginTop: '6px' }}>{item.tenderTitle || item.tenderId}</div>
          <div style={{ fontSize: '12px', color: 'var(--text-muted)', marginTop: '2px' }}>
            {item.tenderRefNo && <span>Organization Tender ID: {item.tenderRefNo} · </span>}{item.tenderAuthority}
          </div>
        </div>
        <div style={{ textAlign: 'right', fontSize: '12px', color: 'var(--text-muted)' }}>
          {item.executive && <div>Executive: <strong>{item.executive}</strong></div>}
          {left && <div>Time left: <strong>{left}</strong></div>}
          {item.filed && <div style={{ color: '#f97316', fontWeight: 600 }}>Already submitted on the portal</div>}
        </div>
      </div>
      {item.request && <RequestNote request={item.request} />}
      <CorrigendumEntries items={item.corrigenda} getDocUrl={getDocUrl} />
      <DecisionButtons busy={busy} whyNotReopen={item.whyNotReopen}
        onDecide={decision => send(decision, item.tenderId, '/decide', { decision, ids: item.corrigenda.map(c => c.id) })} />
      <a href={`/tenders/${encodeURIComponent(item.tenderId)}`} target="_blank" rel="noopener noreferrer" style={{ fontSize: '12px', color: '#3b82f6', textDecoration: 'none', alignSelf: 'flex-start' }}>Open the tender</a>
    </div>
  );
}
