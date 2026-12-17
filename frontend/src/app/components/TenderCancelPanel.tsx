'use client';

import React, { useCallback, useEffect, useState } from 'react';
import { Ban, Undo2, CheckCircle2, XCircle, Loader2 } from 'lucide-react';

/**
 * Cancel a tender from any step. Any team asks with a reason; MIS Team or Admin approves or rejects
 * (one approval is enough). When MIS Team or Admin cancels, the tender is skipped at once. A skipped
 * tender keeps all its data; only Admin can bring it back.
 */

interface CancelRequest {
  id: number;
  status: 'PENDING' | 'APPROVED' | 'REJECTED' | 'WITHDRAWN' | 'RESTORED';
  reason?: string;
  requestedBy?: string;
  requestedRole?: string;
  requestedAt?: string;
  stageAtRequest?: string;
  reviewedBy?: string;
  reviewedRole?: string;
  reviewComment?: string;
  reviewedAt?: string;
  restoredBy?: string;
  restoredAt?: string;
}

interface CancelState {
  skipped: boolean;
  pending: CancelRequest | null;
  requests: CancelRequest[];
  canRequest: boolean;
  cancelsDirectly: boolean;
  canReview: boolean;
  canWithdraw: boolean;
  canRestore: boolean;
}

interface Props {
  tenderId: string;
  tenderStatus?: string | null;
  currentUsername?: string;
  fetchWithAuth: (url: string, options?: RequestInit) => Promise<Response>;
  showToast: (message: string, type: 'success' | 'error') => void;
  /** Called after the tender changed (skipped, restored): the page reloads the tender. */
  onTenderChanged: () => void;
  /**
   * status: the Skipped and "cancel requested" banners (top of the page).
   * action: the Cancel Tender button and its reason form (bottom of the tender page).
   */
  placement: 'status' | 'action';
  /** Changes whenever either placement changed the cancel state, so both read it again. */
  refreshKey?: number;
  /** Called after this placement sent something (request, review, withdraw, restore). */
  onStateChanged?: () => void;
}

function formatWhen(value?: string): string {
  if (!value) return '';
  const d = new Date(value);
  if (isNaN(d.getTime())) return value;
  return d.toLocaleString('en-IN', { day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
}

export default function TenderCancelPanel({ tenderId, tenderStatus, currentUsername, fetchWithAuth, showToast, onTenderChanged, placement, refreshKey, onStateChanged }: Props) {
  const [state, setState] = useState<CancelState | null>(null);
  const [formOpen, setFormOpen] = useState(false);
  const [reason, setReason] = useState('');
  const [reviewComment, setReviewComment] = useState('');
  const [busy, setBusy] = useState(false);

  // fetchWithAuth changes identity on every render of the page; the tender decides what is read.
  const fetchState = useCallback(async (): Promise<CancelState | null> => {
    try {
      const res = await fetchWithAuth(`/api/tenders/${encodeURIComponent(tenderId)}/cancel-request`);
      if (!res.ok) return null;
      const data = await res.json();
      return data && data.success ? (data as CancelState) : null;
    } catch {
      // The panel stays hidden when the state cannot be read.
      return null;
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [tenderId]);

  const load = useCallback(() => {
    fetchState().then(data => { if (data) setState(data); });
  }, [fetchState]);

  useEffect(() => {
    let active = true;
    fetchState().then(data => { if (active && data) setState(data); });
    return () => { active = false; };
  }, [fetchState, tenderStatus, refreshKey]);

  const post = async (url: string, body: Record<string, unknown> | null, done: (data: { message?: string; skipped?: boolean }) => void) => {
    if (busy) return;
    setBusy(true);
    try {
      const res = await fetchWithAuth(url, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: body ? JSON.stringify(body) : undefined
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok || !data.success) {
        showToast(data.error || 'The action could not be completed.', 'error');
      } else {
        done(data);
      }
    } catch {
      showToast('Error communicating with server.', 'error');
    } finally {
      setBusy(false);
      load();
      onStateChanged?.();
    }
  };

  if (!state) return null;

  const submitCancel = () => {
    const text = reason.trim();
    if (!text) {
      showToast('Please write the reason for cancelling this tender.', 'error');
      return;
    }
    const question = state.cancelsDirectly
      ? 'Cancel this tender now? It will be tagged Skipped and no further work can be done on it.'
      : 'Send this cancel request to MIS Team and Admin for approval?';
    if (!window.confirm(question)) return;
    post(`/api/tenders/${encodeURIComponent(tenderId)}/cancel-request`, { reason: text }, data => {
      showToast(data.message || 'Done.', 'success');
      setReason('');
      setFormOpen(false);
      if (data.skipped) onTenderChanged();
    });
  };

  const review = (decision: 'APPROVE' | 'REJECT') => {
    if (!state.pending) return;
    const comment = reviewComment.trim();
    if (decision === 'REJECT' && !comment) {
      showToast('Please write why the cancel request is rejected.', 'error');
      return;
    }
    const question = decision === 'APPROVE'
      ? 'Approve this cancel request? The tender will be tagged Skipped and no further work can be done on it.'
      : 'Reject this cancel request? The tender continues as before.';
    if (!window.confirm(question)) return;
    post(`/api/tenders/cancel-requests/${state.pending.id}/review`, { decision, comment }, data => {
      showToast(data.message || 'Done.', 'success');
      setReviewComment('');
      if (decision === 'APPROVE') onTenderChanged();
    });
  };

  const withdraw = () => {
    if (!state.pending || !window.confirm('Withdraw your cancel request?')) return;
    post(`/api/tenders/cancel-requests/${state.pending.id}/withdraw`, null, data => {
      showToast(data.message || 'Cancel request withdrawn.', 'success');
    });
  };

  const restore = () => {
    if (!window.confirm('Bring this tender back? It gets its earlier status again and work continues from the step it was at.')) return;
    post(`/api/tenders/${encodeURIComponent(tenderId)}/restore`, null, data => {
      showToast(data.message || 'Tender restored.', 'success');
      onTenderChanged();
    });
  };

  const approvedSkip = state.requests.find(r => r.status === 'APPROVED');
  const lastClosed = state.requests.find(r => r.status !== 'PENDING');
  const showRejected = !state.pending && !state.skipped && lastClosed?.status === 'REJECTED'
    && (lastClosed.requestedBy || '').toLowerCase() === (currentUsername || '').toLowerCase();

  const box: React.CSSProperties = {
    background: 'var(--bg-card)',
    border: '1px solid var(--border-color)',
    borderRadius: '12px',
    padding: '16px 20px',
    display: 'flex',
    flexDirection: 'column',
    gap: '10px'
  };
  const textArea: React.CSSProperties = {
    width: '100%',
    minHeight: '64px',
    padding: '8px 12px',
    borderRadius: '6px',
    background: 'var(--bg-app)',
    border: '1px solid var(--border-color)',
    color: 'var(--text-primary)',
    fontSize: '13px',
    resize: 'vertical',
    fontFamily: 'inherit'
  };

  // 1. Skipped tender
  if (state.skipped) {
    if (placement !== 'status') return null;
    return (
      <div style={{ ...box, borderColor: 'rgba(148, 163, 184, 0.5)', background: 'rgba(148, 163, 184, 0.08)' }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: '8px', fontWeight: 800, fontSize: '14px', color: 'var(--text-primary)' }}>
          <Ban size={18} style={{ color: '#94a3b8' }} /> This tender is Skipped (cancelled)
        </div>
        {approvedSkip && (
          <div style={{ fontSize: '12.5px', color: 'var(--text-secondary)', lineHeight: 1.6 }}>
            <div>
              Cancel asked by <strong>{approvedSkip.requestedBy}</strong>{approvedSkip.requestedRole ? ` (${approvedSkip.requestedRole})` : ''}
              {approvedSkip.requestedAt ? ` on ${formatWhen(approvedSkip.requestedAt)}` : ''}
              {approvedSkip.stageAtRequest ? `, at step ${approvedSkip.stageAtRequest.replace(/_/g, ' ').toLowerCase()}` : ''}.
            </div>
            <div>Reason: <em>{approvedSkip.reason}</em></div>
            {approvedSkip.reviewedBy && approvedSkip.reviewedBy !== approvedSkip.requestedBy && (
              <div>
                Approved by <strong>{approvedSkip.reviewedBy}</strong>{approvedSkip.reviewedRole ? ` (${approvedSkip.reviewedRole})` : ''}
                {approvedSkip.reviewedAt ? ` on ${formatWhen(approvedSkip.reviewedAt)}` : ''}
                {approvedSkip.reviewComment ? `: ${approvedSkip.reviewComment}` : ''}
              </div>
            )}
          </div>
        )}
        <div style={{ fontSize: '12px', color: 'var(--text-muted)' }}>
          All data and documents are kept. The workflow below is view only{state.canRestore ? '.' : '; only Admin can bring this tender back.'}
        </div>
        {state.canRestore && (
          <button className="btn btn-primary" style={{ alignSelf: 'flex-start', display: 'flex', alignItems: 'center', gap: '6px' }} disabled={busy} onClick={restore}>
            {busy ? <Loader2 size={14} className="animate-spin" /> : <Undo2 size={14} />} Bring Tender Back
          </button>
        )}
      </div>
    );
  }

  // 2. A cancel request is waiting
  if (state.pending) {
    if (placement !== 'status') return null;
    const p = state.pending;
    return (
      <div style={{ ...box, borderColor: 'rgba(245, 158, 11, 0.45)', background: 'rgba(245, 158, 11, 0.06)' }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: '8px', fontWeight: 800, fontSize: '14px', color: '#f59e0b' }}>
          <Ban size={18} /> Cancel requested, waiting for MIS Team or Admin
        </div>
        <div style={{ fontSize: '12.5px', color: 'var(--text-secondary)', lineHeight: 1.6 }}>
          <div>
            Asked by <strong>{p.requestedBy}</strong>{p.requestedRole ? ` (${p.requestedRole})` : ''}{p.requestedAt ? ` on ${formatWhen(p.requestedAt)}` : ''}.
          </div>
          <div>Reason: <em>{p.reason}</em></div>
          <div style={{ color: 'var(--text-muted)', fontSize: '12px' }}>Work on the tender can continue until the request is approved.</div>
        </div>
        {state.canReview && (
          <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
            <textarea
              value={reviewComment}
              onChange={e => setReviewComment(e.target.value)}
              placeholder="Comment (needed to reject, optional to approve)"
              maxLength={1000}
              style={textArea}
            />
            <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap' }}>
              <button className="btn btn-primary" style={{ display: 'flex', alignItems: 'center', gap: '6px', background: '#ef4444', borderColor: '#ef4444' }} disabled={busy} onClick={() => review('APPROVE')}>
                <CheckCircle2 size={14} /> Approve: Skip Tender
              </button>
              <button className="btn btn-secondary" style={{ display: 'flex', alignItems: 'center', gap: '6px' }} disabled={busy} onClick={() => review('REJECT')}>
                <XCircle size={14} /> Reject: Keep Working
              </button>
            </div>
          </div>
        )}
        {state.canWithdraw && (
          <button className="btn btn-secondary" style={{ alignSelf: 'flex-start' }} disabled={busy} onClick={withdraw}>
            Withdraw My Request
          </button>
        )}
      </div>
    );
  }

  // 3. Nothing waiting: the cancel button (and the last rejection, for the person who asked)
  if (placement !== 'action') return null;
  if (!state.canRequest && !showRejected) return null;
  return (
    // Space below so the floating session badge (bottom left) never covers the button.
    <div style={{ ...box, padding: '20px', gap: '12px', marginBottom: '64px' }}>
      <h3 style={{ margin: 0, fontSize: '14px', fontWeight: 700, color: 'var(--text-primary)', display: 'flex', alignItems: 'center', gap: '8px' }}>
        <Ban size={15} style={{ color: '#ef4444' }} /> Cancel Tender
      </h3>
      {showRejected && lastClosed && (
        <div style={{ fontSize: '12.5px', color: 'var(--text-secondary)', lineHeight: 1.5 }}>
          Your cancel request was rejected by <strong>{lastClosed.reviewedBy}</strong>
          {lastClosed.reviewedAt ? ` on ${formatWhen(lastClosed.reviewedAt)}` : ''}
          {lastClosed.reviewComment ? `: ${lastClosed.reviewComment}` : '.'}
        </div>
      )}
      {state.canRequest && !formOpen && (
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: '12px', flexWrap: 'wrap' }}>
          <span style={{ fontSize: '12.5px', color: 'var(--text-secondary)', lineHeight: 1.5 }}>
            {state.cancelsDirectly
              ? 'Cancel this tender at any step. It is tagged Skipped at once; nothing is deleted.'
              : 'Cancel this tender at any step. MIS Team or Admin approves the request; nothing is deleted.'}
          </span>
          <button className="btn btn-secondary" style={{ marginLeft: 'auto', display: 'flex', alignItems: 'center', gap: '6px', color: '#ef4444', borderColor: 'rgba(239, 68, 68, 0.4)' }} onClick={() => setFormOpen(true)}>
            <Ban size={14} /> Cancel Tender
          </button>
        </div>
      )}
      {state.canRequest && formOpen && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
          <label style={{ fontSize: '12px', fontWeight: 700, color: 'var(--text-primary)' }}>Why should this tender be cancelled?</label>
          <textarea value={reason} onChange={e => setReason(e.target.value)} maxLength={1000} placeholder="Reason (required)" style={textArea} autoFocus />
          <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap' }}>
            <button className="btn btn-primary" style={{ display: 'flex', alignItems: 'center', gap: '6px', background: '#ef4444', borderColor: '#ef4444' }} disabled={busy} onClick={submitCancel}>
              {busy ? <Loader2 size={14} className="animate-spin" /> : <Ban size={14} />}
              {state.cancelsDirectly ? 'Cancel Tender Now' : 'Send Cancel Request'}
            </button>
            <button className="btn btn-secondary" disabled={busy} onClick={() => { setFormOpen(false); setReason(''); }}>
              Keep Tender
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
