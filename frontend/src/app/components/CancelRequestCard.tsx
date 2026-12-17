'use client';

import React, { useState } from 'react';
import { Ban, CheckCircle2, XCircle, ChevronRight, Clock, Undo2, RotateCcw } from 'lucide-react';

/**
 * One request to cancel a tender, shown in the Approvals Center like the other approval requests
 * (queue "Cancellation Requests"). MIS Team or Admin approve it (the tender is tagged Skipped,
 * nothing is deleted) or reject it with a comment (the work continues).
 */

export interface CancelRequestItem {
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
  restoredBy?: string;
  restoredAt?: string;
  tenderTitle?: string;
  refNo?: string;
  authority?: string;
  dueDate?: string;
  misExecutive?: string;
}

interface Props {
  item: CancelRequestItem;
  fetchWithAuth: (url: string, options?: RequestInit) => Promise<Response>;
  showToast: (message: string, type: 'success' | 'error') => void;
  /** Called after the request was approved or rejected, to reload the counts and the list. */
  onChanged: () => void;
}

function timeAgo(value?: string): string {
  if (!value) return '—';
  const diff = Date.now() - new Date(value).getTime();
  if (isNaN(diff)) return '—';
  const mins = Math.max(0, Math.floor(diff / 60000));
  if (mins < 60) return `${mins}m ago`;
  const hrs = Math.floor(mins / 60);
  if (hrs < 24) return `${hrs}h ago`;
  return `${Math.floor(hrs / 24)}d ago`;
}

function formatWhen(value?: string): string {
  if (!value) return '';
  const d = new Date(value);
  if (isNaN(d.getTime())) return value;
  return d.toLocaleString('en-IN', { day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
}

function formatDue(value?: string): string {
  if (!value) return '';
  const day = String(value).split(/[ T]/)[0];
  const d = new Date(day);
  return isNaN(d.getTime()) ? day : d.toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' });
}

const STATUS_BADGE: Record<string, { label: string; color: string; icon: React.ReactNode }> = {
  PENDING: { label: 'Pending', color: '#f59e0b', icon: null },
  APPROVED: { label: 'Approved · Skipped', color: '#10b981', icon: <CheckCircle2 size={12} /> },
  REJECTED: { label: 'Rejected', color: '#ef4444', icon: <XCircle size={12} /> },
  WITHDRAWN: { label: 'Withdrawn', color: '#94a3b8', icon: <Undo2 size={12} /> },
  RESTORED: { label: 'Skipped, brought back', color: '#3b82f6', icon: <RotateCcw size={12} /> },
};

export default function CancelRequestCard({ item, fetchWithAuth, showToast, onChanged }: Props) {
  const [comment, setComment] = useState('');
  const [busy, setBusy] = useState(false);
  const badge = STATUS_BADGE[item.status] || { label: item.status, color: '#94a3b8', icon: null };
  const step = item.stageAtRequest ? item.stageAtRequest.replace(/_/g, ' ').toLowerCase() : '';

  const review = async (decision: 'APPROVE' | 'REJECT') => {
    const text = comment.trim();
    if (decision === 'REJECT' && !text) {
      showToast('Please write why the cancel request is rejected.', 'error');
      return;
    }
    const question = decision === 'APPROVE'
      ? `Approve cancelling tender ${item.tenderId}? It will be tagged Skipped and no further work can be done on it.`
      : `Reject cancelling tender ${item.tenderId}? The tender continues as before.`;
    if (!window.confirm(question)) return;
    setBusy(true);
    try {
      const res = await fetchWithAuth(`/api/tenders/cancel-requests/${item.id}/review`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ decision, comment: text })
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok || !data.success) {
        showToast(data.error || 'The cancel request could not be updated.', 'error');
      } else {
        showToast(data.message || 'Done.', 'success');
        setComment('');
      }
    } catch {
      showToast('Error communicating with server.', 'error');
    } finally {
      setBusy(false);
      onChanged();
    }
  };

  return (
    <div style={{
      background: 'var(--bg-card, rgba(15, 23, 42, 0.45))', border: '1px solid var(--border-color)',
      borderRadius: '8px', padding: '16px 18px', display: 'flex', flexDirection: 'column', gap: '12px'
    }}>
      {/* Top row: status, queue, tender, who asked and when */}
      <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', flexWrap: 'wrap', gap: '8px' }}>
        <div>
          <div style={{ display: 'flex', alignItems: 'center', gap: '6px', flexWrap: 'wrap' }}>
            <span style={{
              fontSize: '11px', fontWeight: '700', color: badge.color, background: `${badge.color}1f`,
              padding: '2px 8px', borderRadius: item.status === 'PENDING' ? '12px' : '4px',
              display: 'inline-flex', alignItems: 'center', gap: '4px'
            }}>
              {badge.icon}{badge.label}
            </span>
            <span style={{
              fontSize: '11px', fontWeight: '600', color: '#ef4444',
              background: 'rgba(239, 68, 68, 0.10)', border: '1px solid rgba(239, 68, 68, 0.28)',
              padding: '2px 8px', borderRadius: '4px', display: 'inline-flex', alignItems: 'center', gap: '4px'
            }}>
              <Ban size={12} /> Cancellation Request
            </span>
          </div>
          <div style={{ fontSize: '15px', fontWeight: '700', color: 'var(--text-primary)', marginTop: '6px' }}>
            {item.tenderTitle || item.tenderId}
          </div>
          <div style={{ fontSize: '12px', color: 'var(--text-muted)', marginTop: '2px' }}>
            {item.refNo && <span>Organization Tender ID: {item.refNo} · </span>}
            {item.authority && <span>{item.authority}</span>}
          </div>
        </div>
        <div style={{ textAlign: 'right', fontSize: '12px', color: 'var(--text-muted)' }}>
          <Clock size={12} style={{ display: 'inline', marginRight: '4px' }} />
          {timeAgo(item.requestedAt)}
          <div style={{ marginTop: '4px' }}>
            Requested by: <strong>{item.requestedBy}</strong>
          </div>
          {item.dueDate && (
            <div style={{ marginTop: '2px' }}>Due: {formatDue(item.dueDate)}</div>
          )}
        </div>
      </div>

      {/* Reason and the step the tender was at */}
      <div style={{
        background: 'rgba(255, 255, 255, 0.025)', border: '1px solid var(--border-color)', borderRadius: '6px',
        padding: '10px 14px', display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: '10px', fontSize: '12px'
      }}>
        <div style={{ gridColumn: '1 / -1' }}>
          <div style={{ color: 'var(--text-muted)', fontSize: '11px', marginBottom: '2px' }}>Reason for cancelling</div>
          <div style={{ color: 'var(--text-primary)', fontWeight: 600, whiteSpace: 'pre-wrap' }}>{item.reason || '—'}</div>
        </div>
        <div>
          <div style={{ color: 'var(--text-muted)', fontSize: '11px', marginBottom: '2px' }}>Step when asked</div>
          <div style={{ color: 'var(--text-primary)', fontWeight: 600, textTransform: 'capitalize' }}>{step || '—'}</div>
        </div>
        <div>
          <div style={{ color: 'var(--text-muted)', fontSize: '11px', marginBottom: '2px' }}>Assigned Executive</div>
          <div style={{ color: 'var(--text-primary)', fontWeight: 600 }}>{item.misExecutive || '—'}</div>
        </div>
        <div>
          <div style={{ color: 'var(--text-muted)', fontSize: '11px', marginBottom: '2px' }}>Asked on</div>
          <div style={{ color: 'var(--text-primary)', fontWeight: 600 }}>{formatWhen(item.requestedAt) || '—'}</div>
        </div>
      </div>

      {/* Decision, once handled */}
      {item.status !== 'PENDING' && (
        <div style={{
          background: 'rgba(255, 255, 255, 0.025)', border: '1px solid var(--border-color)', borderRadius: '6px',
          padding: '10px 14px', fontSize: '12px', color: 'var(--text-secondary)', lineHeight: 1.6
        }}>
          {item.status === 'WITHDRAWN' ? (
            <>Withdrawn by <strong style={{ color: 'var(--text-primary)' }}>{item.requestedBy}</strong>{item.reviewedAt ? ` on ${formatWhen(item.reviewedAt)}` : ''}</>
          ) : (
            <>
              {item.status === 'REJECTED' ? 'Rejected' : 'Approved'} by <strong style={{ color: 'var(--text-primary)' }}>{item.reviewedBy || '—'}</strong>
              {item.reviewedRole ? ` (${item.reviewedRole})` : ''}{item.reviewedAt ? ` on ${formatWhen(item.reviewedAt)}` : ''}
              {item.reviewComment ? <>: <em>{item.reviewComment}</em></> : ''}
            </>
          )}
          {item.status === 'RESTORED' && (
            <div>Brought back by <strong style={{ color: 'var(--text-primary)' }}>{item.restoredBy || '—'}</strong>{item.restoredAt ? ` on ${formatWhen(item.restoredAt)}` : ''}</div>
          )}
        </div>
      )}

      {/* Actions */}
      <div style={{ display: 'flex', alignItems: 'center', gap: '8px', flexWrap: 'wrap' }}>
        <a
          href={`/tenders/${encodeURIComponent(item.tenderId)}`}
          target="_blank"
          rel="noopener noreferrer"
          style={{
            display: 'flex', alignItems: 'center', gap: '5px', padding: '6px 12px', borderRadius: '6px',
            fontSize: '12px', fontWeight: '500', border: '1px solid var(--border-color)',
            color: 'var(--text-secondary)', textDecoration: 'none', background: 'transparent'
          }}
        >
          <ChevronRight size={12} /> View Tender
        </a>

        {item.status === 'PENDING' ? (
          <div style={{ marginLeft: 'auto', display: 'flex', gap: '8px', alignItems: 'center', flexWrap: 'wrap', flex: '1 1 420px', justifyContent: 'flex-end' }}>
            <input
              type="text"
              value={comment}
              onChange={e => setComment(e.target.value)}
              placeholder="Comment (needed to reject)"
              maxLength={1000}
              style={{
                flex: '1 1 200px', maxWidth: '340px', padding: '7px 10px', borderRadius: '6px', background: 'var(--bg-app)',
                border: '1px solid var(--border-color)', color: 'var(--text-primary)', fontSize: '12px'
              }}
            />
            <button
              onClick={() => review('REJECT')}
              disabled={busy}
              style={{
                padding: '7px 14px', borderRadius: '6px', fontSize: '12px', fontWeight: '600',
                border: '1px solid rgba(239, 68, 68, 0.4)', color: '#ef4444', background: 'rgba(239, 68, 68, 0.08)',
                cursor: busy ? 'not-allowed' : 'pointer', display: 'flex', alignItems: 'center', gap: '6px'
              }}
            >
              <XCircle size={13} /> Reject
            </button>
            <button
              onClick={() => review('APPROVE')}
              disabled={busy}
              style={{
                padding: '7px 16px', borderRadius: '6px', fontSize: '12px', fontWeight: '600',
                border: '1px solid #ef4444', color: '#ffffff', background: '#ef4444',
                cursor: busy ? 'not-allowed' : 'pointer', display: 'flex', alignItems: 'center', gap: '6px'
              }}
            >
              <CheckCircle2 size={13} /> Approve: Skip Tender
            </button>
          </div>
        ) : (
          <div style={{ marginLeft: 'auto', fontSize: '12px', color: 'var(--text-muted)' }}>Review Completed</div>
        )}
      </div>
    </div>
  );
}
