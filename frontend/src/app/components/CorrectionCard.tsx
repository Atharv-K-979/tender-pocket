'use client';

import React from 'react';
import { ChevronRight, RotateCcw } from 'lucide-react';
import { formatWhen, timeLeft, type WaitingCorrection } from '@/lib/corrections';

/** A corrected step waiting for its check, in the Approvals Center. It is approved on the tender's page. */
export default function CorrectionCard({ item }: { item: WaitingCorrection }) {
  const left = timeLeft(item.dueAt);
  return (
    <div style={{
      background: 'var(--bg-card, rgba(15, 23, 42, 0.45))', border: '1px solid var(--border-color)',
      borderRadius: '8px', padding: '16px 18px', display: 'flex', flexDirection: 'column', gap: '10px'
    }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', flexWrap: 'wrap', gap: '8px' }}>
        <div>
          <span style={{
            fontSize: '11px', fontWeight: 600, color: '#f97316', background: 'rgba(249, 115, 22, 0.10)', border: '1px solid rgba(249, 115, 22, 0.3)',
            padding: '2px 8px', borderRadius: '4px', display: 'inline-flex', alignItems: 'center', gap: '4px'
          }}>
            <RotateCcw size={12} /> Correction: {item.label}
          </span>
          <div style={{ fontSize: '15px', fontWeight: 700, color: 'var(--text-primary)', marginTop: '6px' }}>{item.tenderTitle || item.tenderId}</div>
          <div style={{ fontSize: '12px', color: 'var(--text-muted)', marginTop: '2px' }}>
            {item.tenderRefNo && <span>Organization Tender ID: {item.tenderRefNo} · </span>}
            {item.tenderAuthority}
          </div>
        </div>
        <div style={{ textAlign: 'right', fontSize: '12px', color: 'var(--text-muted)' }}>
          <div>Sent by: <strong>{item.submittedBy}</strong></div>
          <div>{formatWhen(item.submittedAt)}</div>
          {left && <div>Time left: <strong>{left}</strong></div>}
        </div>
      </div>
      <div style={{ border: '1px solid var(--border-color)', borderRadius: '6px', padding: '10px 14px', fontSize: '12.5px', color: 'var(--text-primary)', lineHeight: 1.6 }}>
        {item.changes.map((change, i) => <div key={i} style={{ overflowWrap: 'anywhere' }}>{change}</div>)}
        {item.reason && <div style={{ color: 'var(--text-muted)' }}>Reason: {item.reason}</div>}
      </div>
      <a
        href={`/tenders/${encodeURIComponent(item.tenderId)}`} target="_blank" rel="noopener noreferrer"
        className="btn btn-primary" style={{ alignSelf: 'flex-start', display: 'inline-flex', alignItems: 'center', gap: '6px', fontSize: '12px', padding: '7px 14px', textDecoration: 'none' }}
      >
        <ChevronRight size={13} /> Open the tender to check it
      </a>
    </div>
  );
}
