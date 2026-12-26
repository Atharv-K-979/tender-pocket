'use client';

import React, { useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { ClipboardCheck, Loader2, X } from 'lucide-react';
import {
  DOCUMENT_CHECKLIST,
  allAnswered,
  checklistCounts,
  parseChecklist,
  sameAnswers,
  type ChecklistAnswer,
  type ChecklistAnswers,
} from '@/lib/documentChecklist';

/**
 * The general tender checklist of Step 5 Track B, filled before the documents go to the MIS Team.
 *
 * The tender page shows one line (how many documents are answered) with a button; the list itself
 * opens in a popup, so the page stays short. The Tender Executive marks every document Yes or No
 * there (or all at once) and saves; everyone else sees the answers.
 */

interface Props {
  /** tender.document_checklist as stored (JSON text), or nothing when it was never saved. */
  stored: string | null | undefined;
  /** The Tender Executive, while the documents are not with the MIS Team and not approved. */
  canEdit: boolean;
  /** Saves the answers; resolves to true when they were saved. */
  onSave: (answers: ChecklistAnswers) => Promise<boolean>;
  /** Told the answers on screen whenever they change (the page sends them with "Submit for MIS Audit"). */
  onAnswersChange?: (answers: ChecklistAnswers) => void;
}

const ANSWER_COLORS: Record<ChecklistAnswer, { color: string; bg: string; border: string }> = {
  Yes: { color: '#10b981', bg: 'rgba(16, 185, 129, 0.15)', border: 'rgba(16, 185, 129, 0.45)' },
  No: { color: '#ef4444', bg: 'rgba(239, 68, 68, 0.12)', border: 'rgba(239, 68, 68, 0.45)' },
};

export default function DocumentChecklist({ stored, canEdit, onSave, onAnswersChange }: Props) {
  const saved = useMemo(() => parseChecklist(stored), [stored]);
  const [answers, setAnswers] = useState<ChecklistAnswers>(saved);
  const [saving, setSaving] = useState(false);
  const [open, setOpen] = useState(false);
  const dirty = !sameAnswers(answers, saved);

  // The tender is read again in the background: take the stored answers, unless there are unsaved changes here.
  const dirtyRef = useRef(false);
  useEffect(() => {
    dirtyRef.current = dirty;
  });
  useEffect(() => {
    if (!dirtyRef.current || !canEdit) setAnswers(saved);
  }, [saved, canEdit]);

  const onAnswersChangeRef = useRef(onAnswersChange);
  useEffect(() => {
    onAnswersChangeRef.current = onAnswersChange;
  });
  useEffect(() => {
    onAnswersChangeRef.current?.(answers);
  }, [answers]);

  /** Closes the popup. Changes that were not saved are dropped, after asking. */
  const close = () => {
    if (saving) return;
    if (dirty) {
      if (!window.confirm('Close without saving your changes to the checklist?')) return;
      setAnswers(saved);
    }
    setOpen(false);
  };
  const closeRef = useRef(close);
  useEffect(() => {
    closeRef.current = close;
  });
  useEffect(() => {
    if (!open) return;
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') closeRef.current();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open]);

  const savedCounts = checklistCounts(saved);
  const savedComplete = savedCounts.answered === savedCounts.total;
  const counts = checklistCounts(answers);

  const choose = (key: string, answer: ChecklistAnswer) => {
    if (!canEdit) return;
    setAnswers(prev => ({ ...prev, [key]: answer }));
  };

  const save = async () => {
    setSaving(true);
    try {
      if (await onSave(answers)) setOpen(false);
    } finally {
      setSaving(false);
    }
  };

  const smallButton: React.CSSProperties = {
    padding: '5px 12px', fontSize: '12px', fontWeight: 700, borderRadius: '6px', cursor: 'pointer',
    background: 'var(--bg-app)', border: '1px solid var(--border-color)', color: 'var(--text-primary)',
  };

  return (
    <>
      {/* The one line on the tender page */}
      <div style={{ background: 'var(--bg-app)', border: '1px solid var(--border-color)', borderRadius: '8px', padding: '10px 12px', display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '10px', flexWrap: 'wrap' }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: '8px', flexWrap: 'wrap' }}>
          <ClipboardCheck size={14} color="#10b981" />
          <span style={{ fontSize: '12px', fontWeight: 800, color: 'var(--text-primary)' }}>Tender Checklist</span>
          <span style={{ fontSize: '11px', color: 'var(--text-muted)' }}>
            {savedCounts.answered === 0
              ? (canEdit ? 'Not filled yet' : 'The Tender Executive has not filled it yet')
              : `${savedCounts.answered} of ${savedCounts.total} answered · ${savedCounts.yes} Yes · ${savedCounts.no} No`}
          </span>
          <span style={{
            fontSize: '10.5px', padding: '2px 8px', borderRadius: '10px', fontWeight: 700,
            background: savedComplete ? 'rgba(16, 185, 129, 0.15)' : 'rgba(245, 158, 11, 0.15)',
            color: savedComplete ? '#10b981' : '#f59e0b',
          }}>
            {savedComplete ? 'Complete ✓' : `${savedCounts.total - savedCounts.answered} not answered`}
          </span>
        </div>
        <button type="button" className="btn btn-secondary" style={{ fontSize: '12px', padding: '6px 12px' }} onClick={() => setOpen(true)}>
          {canEdit ? (savedCounts.answered === 0 ? 'Fill checklist' : 'Edit checklist') : 'View checklist'}
        </button>
      </div>

      {/* The popup with the list */}
      {open && typeof document !== 'undefined' && createPortal(
        <div className="modal-backdrop" onClick={close}>
          <div className="modal-content" role="dialog" aria-modal="true" aria-label="Tender Checklist" style={{ maxWidth: '720px' }} onClick={(e) => e.stopPropagation()}>
            <header className="modal-header">
              <div>
                <h3 className="modal-title">Tender Checklist</h3>
                <span style={{ fontSize: '12px', color: 'var(--text-muted)' }}>
                  {counts.answered} of {counts.total} answered · {counts.yes} Yes · {counts.no} No
                </span>
              </div>
              <button type="button" className="modal-close" onClick={close} aria-label="Close">
                <X size={18} />
              </button>
            </header>

            <div className="modal-body" style={{ padding: '16px 20px', display: 'flex', flexDirection: 'column', gap: '12px' }}>
              <span style={{ fontSize: '12px', color: 'var(--text-muted)' }}>
                {canEdit
                  ? 'Mark every document as attached (Yes) or not attached (No). All of them need an answer before the documents can go to the MIS Team.'
                  : counts.answered === 0
                    ? 'The Tender Executive has not filled the checklist yet.'
                    : 'Filled by the Tender Executive: Yes means the document is attached.'}
              </span>

              {canEdit && (
                <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap' }}>
                  <button type="button" style={{ ...smallButton, color: ANSWER_COLORS.Yes.color, borderColor: ANSWER_COLORS.Yes.border }} onClick={() => setAnswers(allAnswered('Yes'))}>
                    Yes to all
                  </button>
                  <button type="button" style={{ ...smallButton, color: ANSWER_COLORS.No.color, borderColor: ANSWER_COLORS.No.border }} onClick={() => setAnswers(allAnswered('No'))}>
                    No to all
                  </button>
                </div>
              )}

              <div style={{ border: '1px solid var(--border-color)', borderRadius: '8px' }}>
                {DOCUMENT_CHECKLIST.map((item, index) => {
                  const answer = answers[item.key];
                  return (
                    <div
                      key={item.key}
                      style={{
                        display: 'flex', alignItems: 'center', gap: '10px', padding: '8px 12px', fontSize: '13px',
                        borderTop: index === 0 ? 'none' : '1px solid var(--border-color)',
                        background: canEdit && !answer ? 'rgba(245, 158, 11, 0.05)' : 'transparent',
                      }}
                    >
                      <span style={{ width: '24px', color: 'var(--text-muted)', fontSize: '12px', flexShrink: 0 }}>{index + 1}.</span>
                      <span style={{ flex: 1, color: 'var(--text-primary)' }}>{item.name}</span>
                      {canEdit ? (
                        <div role="radiogroup" aria-label={item.name} style={{ display: 'flex', gap: '6px', flexShrink: 0 }}>
                          {(['Yes', 'No'] as ChecklistAnswer[]).map(option => {
                            const selected = answer === option;
                            const colors = ANSWER_COLORS[option];
                            return (
                              <button
                                key={option}
                                type="button"
                                role="radio"
                                aria-checked={selected}
                                onClick={() => choose(item.key, option)}
                                style={{
                                  minWidth: '48px', padding: '4px 10px', fontSize: '12px', fontWeight: 700, borderRadius: '6px', cursor: 'pointer',
                                  background: selected ? colors.bg : 'transparent',
                                  border: `1px solid ${selected ? colors.border : 'var(--border-color)'}`,
                                  color: selected ? colors.color : 'var(--text-muted)',
                                }}
                              >
                                {option}
                              </button>
                            );
                          })}
                        </div>
                      ) : (
                        <span style={{
                          minWidth: '48px', textAlign: 'center', padding: '3px 10px', fontSize: '12px', fontWeight: 700, borderRadius: '6px', flexShrink: 0,
                          background: answer ? ANSWER_COLORS[answer].bg : 'transparent',
                          border: `1px solid ${answer ? ANSWER_COLORS[answer].border : 'var(--border-color)'}`,
                          color: answer ? ANSWER_COLORS[answer].color : 'var(--text-muted)',
                        }}>
                          {answer || '—'}
                        </span>
                      )}
                    </div>
                  );
                })}
              </div>
            </div>

            <footer className="modal-footer" style={{ alignItems: 'center' }}>
              {canEdit ? (
                <>
                  <span style={{ flex: 1, fontSize: '12px', color: counts.answered < counts.total ? '#f59e0b' : 'var(--text-muted)' }}>
                    {counts.answered < counts.total
                      ? `${counts.total - counts.answered} not answered yet. You can save and finish later.`
                      : 'Every document is answered.'}
                  </span>
                  <button type="button" className="btn btn-secondary" disabled={saving} onClick={close} style={{ fontSize: '13px' }}>
                    Cancel
                  </button>
                  <button type="button" className="btn btn-primary" disabled={saving || !dirty} onClick={save} style={{ fontSize: '13px', opacity: saving || !dirty ? 0.6 : 1 }}>
                    {saving ? <><Loader2 size={13} className="animate-spin" /> Saving...</> : 'Save checklist'}
                  </button>
                </>
              ) : (
                <button type="button" className="btn btn-secondary" onClick={close} style={{ fontSize: '13px' }}>
                  Close
                </button>
              )}
            </footer>
          </div>
        </div>,
        document.body
      )}
    </>
  );
}
