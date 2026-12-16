'use client';

import React, { useCallback, useEffect, useState } from 'react';
import { Ban, CheckCircle2, XCircle, ExternalLink, RefreshCw } from 'lucide-react';

/**
 * MIS Team and Admin: requests to cancel a tender. Approving tags the tender "Skipped" (nothing is
 * deleted); rejecting lets the work continue. One approval, by MIS Team or Admin, is enough.
 */

interface CancelRequestItem {
  id: number;
  tenderId: string;
  status: string;
  reason?: string;
  requestedBy?: string;
  requestedRole?: string;
  requestedAt?: string;
  stageAtRequest?: string;
  reviewedBy?: string;
  reviewedRole?: string;
  reviewComment?: string;
  reviewedAt?: string;
  tenderTitle?: string;
  refNo?: string;
  dueDate?: string;
  misExecutive?: string;
}

interface Props {
  fetchWithAuth: (url: string, options?: RequestInit) => Promise<Response>;
  showToast: (message: string, type: 'success' | 'error') => void;
}

const STATUS_LABEL: Record<string, string> = {
  PENDING: 'Waiting',
  APPROVED: 'Approved (Skipped)',
  REJECTED: 'Rejected',
  WITHDRAWN: 'Withdrawn',
  RESTORED: 'Skipped, then brought back'
};

function formatWhen(value?: string): string {
  if (!value) return '';
  const d = new Date(value);
  if (isNaN(d.getTime())) return value;
  return d.toLocaleString('en-IN', { day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
}

export default function CancelRequestsQueue({ fetchWithAuth, showToast }: Props) {
  const [view, setView] = useState<'PENDING' | 'ALL'>('PENDING');
  const [items, setItems] = useState<CancelRequestItem[]>([]);
  const [pendingCount, setPendingCount] = useState(0);
  const [loading, setLoading] = useState(false);
  const [comments, setComments] = useState<Record<number, string>>({});
  const [busyId, setBusyId] = useState<number | null>(null);

  const fetchQueue = useCallback(async (): Promise<{ requests: CancelRequestItem[]; pendingCount: number } | null> => {
    try {
      const res = await fetchWithAuth(`/api/tenders/cancel-requests?status=${view}`);
      const data = await res.json().catch(() => ({}));
      if (!res.ok || !data.success) return null;
      return { requests: Array.isArray(data.requests) ? data.requests : [], pendingCount: Number(data.pendingCount) || 0 };
    } catch {
      // Left as it was; the refresh button tries again.
      return null;
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view]);

  const apply = (data: { requests: CancelRequestItem[]; pendingCount: number } | null) => {
    if (!data) return;
    setItems(data.requests);
    setPendingCount(data.pendingCount);
  };

  const load = useCallback(async () => {
    setLoading(true);
    try {
      apply(await fetchQueue());
    } finally {
      setLoading(false);
    }
  }, [fetchQueue]);

  useEffect(() => {
    let active = true;
    fetchQueue().then(data => { if (active) apply(data); });
    return () => { active = false; };
  }, [fetchQueue]);

  const review = async (item: CancelRequestItem, decision: 'APPROVE' | 'REJECT') => {
    const comment = (comments[item.id] || '').trim();
    if (decision === 'REJECT' && !comment) {
      showToast('Please write why the cancel request is rejected.', 'error');
      return;
    }
    const question = decision === 'APPROVE'
      ? `Approve cancelling tender ${item.tenderId}? It will be tagged Skipped and no further work can be done on it.`
      : `Reject cancelling tender ${item.tenderId}? The tender continues as before.`;
    if (!window.confirm(question)) return;
    setBusyId(item.id);
    try {
      const res = await fetchWithAuth(`/api/tenders/cancel-requests/${item.id}/review`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ decision, comment })
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok || !data.success) {
        showToast(data.error || 'The cancel request could not be updated.', 'error');
      } else {
        showToast(data.message || 'Done.', 'success');
        setComments(prev => { const next = { ...prev }; delete next[item.id]; return next; });
      }
    } catch {
      showToast('Error communicating with server.', 'error');
    } finally {
      setBusyId(null);
      load();
    }
  };

  // Nothing waiting and the history is not open: keep the Approvals Center as it was.
  if (view === 'PENDING' && pendingCount === 0 && items.length === 0) {
    return (
      <div style={{ display: 'flex', justifyContent: 'flex-end', marginBottom: '12px' }}>
        <button className="btn btn-secondary" style={{ fontSize: '11.5px', padding: '5px 12px', display: 'flex', alignItems: 'center', gap: '6px' }} onClick={() => setView('ALL')}>
          <Ban size={13} /> Cancel request history
        </button>
      </div>
    );
  }

  return (
    <div style={{ background: 'var(--bg-card)', border: '1px solid rgba(239, 68, 68, 0.3)', borderRadius: '12px', padding: '16px 20px', marginBottom: '20px', display: 'flex', flexDirection: 'column', gap: '12px' }}>
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: '12px', flexWrap: 'wrap' }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: '8px', fontWeight: 800, fontSize: '15px', color: 'var(--text-primary)' }}>
          <Ban size={18} style={{ color: '#ef4444' }} /> Cancel Requests
          <span style={{ fontSize: '11px', fontWeight: 700, padding: '2px 8px', borderRadius: '10px', background: 'rgba(239, 68, 68, 0.12)', color: '#ef4444' }}>
            {pendingCount} waiting
          </span>
        </div>
        <div style={{ display: 'flex', gap: '6px' }}>
          <button className={`btn ${view === 'PENDING' ? 'btn-primary' : 'btn-secondary'}`} style={{ fontSize: '11.5px', padding: '5px 12px' }} onClick={() => setView('PENDING')}>Waiting</button>
          <button className={`btn ${view === 'ALL' ? 'btn-primary' : 'btn-secondary'}`} style={{ fontSize: '11.5px', padding: '5px 12px' }} onClick={() => setView('ALL')}>History</button>
          <button className="btn btn-secondary" style={{ fontSize: '11.5px', padding: '5px 10px' }} onClick={load} disabled={loading} title="Refresh">
            <RefreshCw size={13} className={loading ? 'animate-spin' : ''} />
          </button>
        </div>
      </div>
      <p style={{ margin: 0, fontSize: '12px', color: 'var(--text-muted)' }}>
        Approving tags the tender Skipped (nothing is deleted, only Admin can bring it back). One approval from MIS Team or Admin is enough.
      </p>

      {items.length === 0 && (
        <div style={{ fontSize: '12.5px', color: 'var(--text-secondary)', padding: '8px 0' }}>
          {view === 'PENDING' ? 'No cancel requests are waiting.' : 'No cancel requests yet.'}
        </div>
      )}

      {items.map(item => (
        <div key={item.id} style={{ border: '1px solid var(--border-color)', borderRadius: '10px', padding: '12px 14px', display: 'flex', flexDirection: 'column', gap: '8px', background: 'var(--bg-app)' }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: '12px', flexWrap: 'wrap' }}>
            <div style={{ minWidth: 0 }}>
              <div style={{ fontSize: '13px', fontWeight: 700, color: 'var(--text-primary)' }}>
                {item.tenderTitle || item.tenderId}
              </div>
              <div style={{ fontSize: '11.5px', color: 'var(--text-muted)' }}>
                ID {item.tenderId}{item.refNo ? ` · ${item.refNo}` : ''}{item.dueDate ? ` · due ${String(item.dueDate).split(' ')[0]}` : ''}
                {item.stageAtRequest ? ` · step ${item.stageAtRequest.replace(/_/g, ' ').toLowerCase()}` : ''}
              </div>
            </div>
            <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
              {view === 'ALL' && (
                <span style={{ fontSize: '11px', fontWeight: 700, padding: '2px 8px', borderRadius: '10px', background: 'rgba(148, 163, 184, 0.15)', color: 'var(--text-secondary)' }}>
                  {STATUS_LABEL[item.status] || item.status}
                </span>
              )}
              <a href={`/tenders/${encodeURIComponent(item.tenderId)}`} style={{ fontSize: '12px', color: '#3b82f6', textDecoration: 'none', display: 'flex', alignItems: 'center', gap: '4px' }}>
                Open tender <ExternalLink size={12} />
              </a>
            </div>
          </div>
          <div style={{ fontSize: '12.5px', color: 'var(--text-secondary)', lineHeight: 1.5 }}>
            Asked by <strong>{item.requestedBy}</strong>{item.requestedRole ? ` (${item.requestedRole})` : ''}{item.requestedAt ? ` on ${formatWhen(item.requestedAt)}` : ''}
            <br />Reason: <em>{item.reason}</em>
            {item.status !== 'PENDING' && item.reviewedBy && (
              <>
                <br />{item.status === 'REJECTED' ? 'Rejected' : 'Handled'} by <strong>{item.reviewedBy}</strong>
                {item.reviewedAt ? ` on ${formatWhen(item.reviewedAt)}` : ''}{item.reviewComment ? `: ${item.reviewComment}` : ''}
              </>
            )}
          </div>
          {item.status === 'PENDING' && (
            <div style={{ display: 'flex', gap: '8px', alignItems: 'center', flexWrap: 'wrap' }}>
              <input
                type="text"
                value={comments[item.id] || ''}
                onChange={e => setComments(prev => ({ ...prev, [item.id]: e.target.value }))}
                placeholder="Comment (needed to reject)"
                maxLength={1000}
                style={{ flex: '1 1 240px', padding: '7px 10px', borderRadius: '6px', background: 'var(--bg-card)', border: '1px solid var(--border-color)', color: 'var(--text-primary)', fontSize: '12.5px' }}
              />
              <button className="btn btn-primary" style={{ fontSize: '12px', padding: '6px 12px', display: 'flex', alignItems: 'center', gap: '6px', background: '#ef4444', borderColor: '#ef4444' }} disabled={busyId === item.id} onClick={() => review(item, 'APPROVE')}>
                <CheckCircle2 size={13} /> Approve: Skip
              </button>
              <button className="btn btn-secondary" style={{ fontSize: '12px', padding: '6px 12px', display: 'flex', alignItems: 'center', gap: '6px' }} disabled={busyId === item.id} onClick={() => review(item, 'REJECT')}>
                <XCircle size={13} /> Reject
              </button>
            </div>
          )}
        </div>
      ))}
    </div>
  );
}
