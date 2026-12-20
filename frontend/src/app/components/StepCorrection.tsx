'use client';

import React, { useState } from 'react';
import { CheckCircle2, History, Loader2, RotateCcw, XCircle } from 'lucide-react';
import {
  CORRECTION_LOOK, formatWhen, timeLeft,
  type CorrectionInfo, type CorrectionStepName, type CorrectionStepView, type CorrectionsView
} from '@/lib/corrections';
import TenderProductsEditor, {
  productRowsForSave, productRowsFromResponse, validateProductRows, type TenderProductRow, type TenderProductsResponse
} from './TenderProductsEditor';

/**
 * "Reopen for correction" of one step, shown inside that step's card: the button, the correction form of
 * the step's owner, the check by its usual checker, the amber "Check again" and the step's history.
 * The server decides who may do what; this only shows it.
 */

interface Props {
  step: CorrectionStepName;
  view: CorrectionsView | null;
  tenderId: string;
  fetchWithAuth: (url: string, options?: RequestInit) => Promise<Response>;
  showToast: (message: string, type: 'success' | 'error') => void;
  /** Called after anything changed: the page reloads the tender and its corrections. */
  onChanged: () => void;
  /** Logins that can be assigned (Assignment). */
  executives?: string[];
  /** How the documents of this step are generated again (technical specification, bid documents). */
  documentTools?: React.ReactNode;
  getDocUrl: (path: string) => string;
}

const inputStyle: React.CSSProperties = {
  padding: '8px 10px', borderRadius: '6px', border: '1px solid var(--border-color)', background: 'var(--bg-app)',
  color: 'var(--text-primary)', fontSize: '12.5px', outline: 'none', width: '100%', fontFamily: 'inherit'
};
const labelStyle: React.CSSProperties = { fontSize: '11px', fontWeight: 700, color: 'var(--text-muted)', marginBottom: '4px', display: 'block' };
const gridStyle: React.CSSProperties = { display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: '10px' };
const rowStyle: React.CSSProperties = { display: 'flex', gap: '8px', flexWrap: 'wrap', alignItems: 'center' };
const iconButton: React.CSSProperties = { display: 'inline-flex', alignItems: 'center', gap: '6px', fontSize: '12px', padding: '7px 14px' };

function Field({ label, children }: { label: string; children: React.ReactNode }) {
  return <label style={{ display: 'block', minWidth: 0 }}><span style={labelStyle}>{label}</span>{children}</label>;
}

function ChangeList({ changes }: { changes: string[] }) {
  if (changes.length === 0) return null;
  return (
    <ul style={{ margin: 0, paddingLeft: '18px', fontSize: '12.5px', color: 'var(--text-primary)', lineHeight: 1.6 }}>
      {changes.map((change, i) => <li key={i} style={{ overflowWrap: 'anywhere' }}>{change}</li>)}
    </ul>
  );
}

const textOf = (value: unknown): string => (value === null || value === undefined ? '' : String(value));

export default function StepCorrection(props: Props) {
  const { step, view, tenderId, fetchWithAuth, showToast, onChanged } = props;
  const [reopening, setReopening] = useState(false);
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [showHistory, setShowHistory] = useState(false);

  const info = view?.steps.find(s => s.step === step);
  if (!view || !info) return null;
  const history = view.history.filter(c => c.step === step && (c.status === 'DONE' || c.status === 'CANCELLED'));
  if (!info.state && !info.canReopen && history.length === 0) return null;

  const base = `/api/tenders/${encodeURIComponent(tenderId)}/corrections`;

  const send = async (path: string, body: FormData | Record<string, unknown>): Promise<boolean> => {
    if (busy) return false;
    setBusy(true);
    try {
      const form = body instanceof FormData;
      const res = await fetchWithAuth(`${base}${path}`, {
        method: 'POST',
        headers: form ? undefined : { 'Content-Type': 'application/json' },
        body: form ? body : JSON.stringify(body)
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok || !data.success) {
        showToast(data.error || 'The action could not be completed.', 'error');
        return false;
      }
      if (data.message) showToast(data.message, 'success');
      return true;
    } catch {
      showToast('Error communicating with server.', 'error');
      return false;
    } finally {
      setBusy(false);
      onChanged();
    }
  };

  const reopen = async () => {
    if (!reason.trim()) {
      showToast('Please write in one line why this step is reopened.', 'error');
      return;
    }
    if (await send('', { step, reason: reason.trim() })) {
      setReopening(false);
      setReason('');
    }
  };

  const look = info.state ? CORRECTION_LOOK[info.state] : null;
  const left = timeLeft(view.dueAt);

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '10px', marginBottom: '14px' }}>
      {/* Nothing open: the button, and the earlier corrections of this step */}
      <div style={{ ...rowStyle, justifyContent: 'flex-end' }}>
        {history.length > 0 && (
          <button type="button" className="btn btn-secondary" style={iconButton} onClick={() => setShowHistory(v => !v)}>
            <History size={13} /> {showHistory ? 'Hide corrections' : `Corrections (${history.length})`}
          </button>
        )}
        {info.canReopen && !reopening && (
          <button type="button" className="btn btn-secondary" style={{ ...iconButton, color: '#f97316', borderColor: 'rgba(249, 115, 22, 0.45)' }} onClick={() => setReopening(true)}>
            <RotateCcw size={13} /> Reopen for correction
          </button>
        )}
      </div>

      {showHistory && history.map(c => <HistoryEntry key={c.id} correction={c} />)}

      {info.canReopen && reopening && (
        <Box color="#f97316" title={`Reopen "${info.label}" for correction`}>
          <Field label="Why is it reopened? (required)">
            <input
              type="text" autoFocus value={reason} maxLength={300} style={inputStyle}
              placeholder="e.g. Quantity is 350, not 300"
              onChange={e => setReason(e.target.value)}
              onKeyDown={e => { if (e.key === 'Enter') { e.preventDefault(); reopen(); } }}
            />
          </Field>
          <div style={{ fontSize: '12.5px', color: 'var(--text-secondary)', lineHeight: 1.6 }}>
            {info.checkedBy && <div>Checked again by: <strong>{info.checkedBy}</strong></div>}
            <div>
              Steps to check again if their values change: <strong>{info.checkAgain.length ? info.checkAgain.join(', ') : 'none'}</strong>
            </div>
            {left && <div>Time left to the due date: <strong>{left}</strong></div>}
            <div>Final submission is locked until the correction is finished. All other work is kept.</div>
            {view.filed && step !== 'OUTCOME' && (
              <div style={{ color: '#f97316', fontWeight: 600 }}>This bid is already on the portal, so it has to be revised there too.</div>
            )}
          </div>
          <div style={rowStyle}>
            <button type="button" className="btn btn-primary" style={{ ...iconButton, background: '#f97316', borderColor: '#f97316' }} disabled={busy} onClick={reopen}>
              {busy ? <Loader2 size={13} className="animate-spin" /> : <RotateCcw size={13} />} Reopen this step
            </button>
            <button type="button" className="btn btn-secondary" style={iconButton} disabled={busy} onClick={() => { setReopening(false); setReason(''); }}>Close</button>
          </div>
        </Box>
      )}

      {look && info.correction && (
        <Box color={look.color} title={look.label}>
          <CorrectionSummary correction={info.correction} />
          {info.correction.canCorrect ? (
            // A new form whenever the correction comes back from its check, so it starts with the values sent before.
            <CorrectionForm key={`${info.correction.id}-${info.correction.status}`} {...props} info={info} correction={info.correction} busy={busy} send={send} />
          ) : info.correction.canCheck ? (
            <CheckPanel key={info.correction.id} {...props} info={info} correction={info.correction} busy={busy} send={send} />
          ) : (
            <div style={{ fontSize: '12px', color: 'var(--text-muted)' }}>
              {info.correction.status === 'CHECKING' ? `Waiting for ${info.checkedBy || 'the checker'}.` : 'Waiting for the owner of this step to correct it.'}
            </div>
          )}
          {info.correction.canCancel && (
            <button
              type="button" className="btn btn-secondary" style={{ ...iconButton, alignSelf: 'flex-start' }} disabled={busy}
              onClick={() => {
                if (window.confirm('Cancel this correction? The step stays as it was.')) send(`/${info.correction!.id}/cancel`, {});
              }}
            >
              Cancel correction
            </button>
          )}
        </Box>
      )}

      {info.recheck && !info.correction && (
        <RecheckBox info={info} busy={busy} send={send} />
      )}
    </div>
  );
}

function Box({ color, title, children }: { color: string; title: string; children: React.ReactNode }) {
  return (
    <div style={{ border: `1px solid ${color}73`, background: `${color}12`, borderRadius: '10px', padding: '14px 16px', display: 'flex', flexDirection: 'column', gap: '10px' }}>
      <div style={{ fontSize: '13px', fontWeight: 800, color }}>{title}</div>
      {children}
    </div>
  );
}

function CorrectionSummary({ correction: c }: { correction: CorrectionInfo }) {
  return (
    <div style={{ fontSize: '12.5px', color: 'var(--text-secondary)', lineHeight: 1.6 }}>
      <div>
        Reopened by <strong>{c.reopenedBy}</strong>{c.reopenedRole ? ` (${c.reopenedRole})` : ''}{c.reopenedAt ? ` on ${formatWhen(c.reopenedAt)}` : ''}
      </div>
      {c.reason && <div>Reason: <em>{c.reason}</em></div>}
      {c.status === 'RETURNED' && (
        <div style={{ color: '#ef4444', fontWeight: 600 }}>
          Sent back by {c.reviewedBy}{c.reviewComment ? `: ${c.reviewComment}` : ''}
        </div>
      )}
    </div>
  );
}

function HistoryEntry({ correction: c }: { correction: CorrectionInfo }) {
  return (
    <div style={{ border: '1px solid var(--border-color)', borderRadius: '8px', padding: '10px 14px', fontSize: '12px', color: 'var(--text-secondary)', lineHeight: 1.6 }}>
      <strong style={{ color: 'var(--text-primary)' }}>{c.status === 'CANCELLED' ? 'Correction cancelled' : 'Corrected'}</strong>
      {c.closedAt ? ` on ${formatWhen(c.closedAt)}` : ''}
      <ChangeList changes={c.status === 'DONE' ? c.changes : []} />
      {c.reason && <div>Reason: <em>{c.reason}</em></div>}
      <div>
        Reopened by {c.reopenedBy}{c.submittedBy ? `, corrected by ${c.submittedBy}` : ''}
        {c.status === 'DONE' && c.reviewedBy ? `, approved by ${c.reviewedBy}` : ''}
        {c.status === 'DONE' && c.reviewComment ? ` (${c.reviewComment})` : ''}
      </div>
      {c.rechecks.map((r, i) => (
        <div key={i}>
          {r.label}: {r.status === 'OPEN' ? 'still to check again' : `${r.status === 'STILL_CORRECT' ? 'still correct' : 'updated'}, ${r.closedBy}${r.closedAt ? `, ${formatWhen(r.closedAt)}` : ''}`}
        </div>
      ))}
    </div>
  );
}

type Send = (path: string, body: FormData | Record<string, unknown>) => Promise<boolean>;

function RecheckBox({ info, busy, send }: { info: CorrectionStepView; busy: boolean; send: Send }) {
  const recheck = info.recheck!;
  const filing = info.step === 'SUBMISSION';
  const reasons = recheck.because.map(c => `${c.label} was corrected`);
  if (recheck.corrigenda.length > 0) reasons.push('Reopened from step 1 after a corrigendum');
  return (
    <Box color={CORRECTION_LOOK.RECHECK.color} title={filing ? 'Confirm the filing again' : recheck.corrigenda.length > 0 ? 'Check again after the corrigendum' : 'Check again'}>
      {recheck.corrigenda.length > 0 && (
        <div style={{ fontSize: '12.5px', color: 'var(--text-secondary)' }}>
          <div>The tender was reopened from step 1. Is this step still right with these changes?</div>
          <ChangeList changes={[...new Set(recheck.corrigenda.flatMap(c => c.changes))]} />
          {recheck.corrigenda.some(c => c.document || c.documentUrl) && (
            <a href="#corrigendum-section" style={{ fontSize: '12px', fontWeight: 600, color: '#3b82f6', textDecoration: 'none' }}>Open the documents in the Corrigendum section</a>
          )}
        </div>
      )}
      {recheck.because.map(c => (
        <div key={c.id} style={{ fontSize: '12.5px', color: 'var(--text-secondary)' }}>
          <div>{c.label} was corrected{c.closedBy ? ` by ${c.submittedBy || c.closedBy}` : ''}{c.closedAt ? ` on ${formatWhen(c.closedAt)}` : ''}:</div>
          <ChangeList changes={c.changes} />
        </div>
      ))}
      {recheck.waitsFor ? (
        <div style={{ fontSize: '12px', color: 'var(--text-muted)' }}>The steps are checked in order. First: <strong>{recheck.waitsFor}</strong>.</div>
      ) : recheck.waitsForOthers ? (
        <div style={{ fontSize: '12px', color: 'var(--text-muted)' }}>Finish the other steps first. Then revise the bid on the portal and confirm its filing here.</div>
      ) : recheck.canConfirm || recheck.canUpdate ? (
        <div style={rowStyle}>
          {recheck.canConfirm && (
            <button
              type="button" className="btn btn-primary" style={{ ...iconButton, background: '#10b981', borderColor: '#10b981' }} disabled={busy}
              onClick={() => {
                if (filing && !window.confirm('Is the bid on the portal revised with the corrected values?')) return;
                send('/confirm', { step: info.step, recheckIds: recheck.ids });
              }}
            >
              <CheckCircle2 size={13} /> {filing ? 'Revised on the portal: confirm filing' : 'Still correct'}
            </button>
          )}
          {recheck.canUpdate && (
            <button
              type="button" className="btn btn-secondary" style={iconButton} disabled={busy}
              onClick={() => send('', { step: info.step, reason: reasons.join('; ').slice(0, 300) })}
            >
              <RotateCcw size={13} /> Update this step
            </button>
          )}
        </div>
      ) : (
        <div style={{ fontSize: '12px', color: 'var(--text-muted)' }}>Waiting for the owner of this step.</div>
      )}
    </Box>
  );
}

interface PartProps extends Props {
  info: CorrectionStepView;
  correction: CorrectionInfo;
  busy: boolean;
  send: Send;
}

/** The step's own form, starting with its present values. */
function CorrectionForm({ step, info, correction, busy, send, executives = [], documentTools, getDocUrl, showToast }: PartProps) {
  const values = correction.values || {};
  const [form, setForm] = useState<Record<string, string>>(() => ({
    misExecutive: textOf(values.misExecutive),
    quotedQty: textOf(values.quotedQty),
    emdApplicable: String(values.emdApplicable === true),
    emdAmountActual: textOf(values.emdAmountActual),
    emdPaymentMode: textOf(values.emdPaymentMode),
    emdPaymentRef: textOf(values.emdPaymentRef),
    emdPaymentDate: textOf(values.emdPaymentDate),
    tpcPurchasePrice: textOf(values.tpcPurchasePrice),
    misFinalPrice: textOf(values.misFinalPrice),
    remarks: '',
    outcome: textOf(values.outcome),
    lossReason: textOf(values.lossReason)
  }));
  const [products, setProducts] = useState<TenderProductRow[]>(() =>
    productRowsFromResponse({ success: true, products: values.products as TenderProductsResponse['products'] }));

  const set = (key: string) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) =>
    setForm(prev => ({ ...prev, [key]: e.target.value }));
  const text = (key: string, label: string, type = 'text') => (
    <Field label={label}>
      <input type={type} value={form[key]} maxLength={255} min={type === 'number' ? 0 : undefined} step={type === 'number' ? 'any' : undefined} style={inputStyle} onChange={set(key)} />
    </Field>
  );

  const documents = step === 'TECH_SPEC' || step === 'BID_DOCS';
  const toChecker = step === 'TECH_SPEC' || step === 'EMD' || (step === 'PRICING' && values.tpcCorrects === true);
  const receipt = textOf(values.emdReceiptDocPath);

  const submit = () => {
    const pick = (...keys: string[]) => Object.fromEntries(keys.map(k => [k, form[k].trim()]));
    let body: Record<string, unknown> = {};
    if (step === 'ASSIGNMENT') {
      const error = validateProductRows(products, { requireQuantities: products.length > 1, requireModels: false });
      if (error) { showToast(error, 'error'); return; }
      body = { ...pick('misExecutive', 'quotedQty'), products: productRowsForSave(products) };
    } else if (step === 'EMD') {
      body = pick('emdApplicable', 'emdAmountActual', 'emdPaymentMode', 'emdPaymentRef', 'emdPaymentDate');
    } else if (step === 'PRICING') {
      body = pick('tpcPurchasePrice', 'misFinalPrice');
    } else if (step === 'OUTCOME') {
      body = pick('outcome', 'lossReason');
    } else if (!documents) {
      body = pick('remarks');
    }
    send(`/${correction.id}/submit`, body);
  };

  const attachReceipt = (file: File | undefined) => {
    if (!file) return;
    const data = new FormData();
    data.append('file', file);
    send(`/${correction.id}/receipt`, data);
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
      {step === 'ASSIGNMENT' && (
        <>
          <div style={gridStyle}>
            <Field label="Executive">
              <select value={form.misExecutive} onChange={set('misExecutive')} style={inputStyle}>
                {!executives.includes(form.misExecutive) && <option value={form.misExecutive}>{form.misExecutive || 'Select'}</option>}
                {executives.map(name => <option key={name} value={name}>{name}</option>)}
              </select>
            </Field>
            {text('quotedQty', 'Quoted quantity', 'number')}
          </div>
          <TenderProductsEditor idPrefix="correct-products" rows={products} onChange={setProducts} showModel={false} disabled={busy} />
        </>
      )}

      {step === 'EMD' && (
        <>
          <Field label="Is EMD required?">
            <select value={form.emdApplicable} onChange={set('emdApplicable')} style={inputStyle}>
              <option value="true">Yes, EMD is required</option>
              <option value="false">No, exempt / not applicable</option>
            </select>
          </Field>
          {form.emdApplicable === 'true' && (
            <>
              <div style={gridStyle}>
                {text('emdAmountActual', 'Actual amount (₹)', 'number')}
                {text('emdPaymentMode', 'Payment mode')}
                {text('emdPaymentRef', 'Beneficiary name (transferred to)')}
                {text('emdPaymentDate', 'Payment date', 'date')}
              </div>
              <Field label="Payment receipt (optional, confidential)">
                <input type="file" disabled={busy} style={{ fontSize: '12px', color: 'var(--text-primary)' }} onChange={e => { attachReceipt(e.target.files?.[0]); e.target.value = ''; }} />
              </Field>
              {receipt && (
                <a href={getDocUrl(receipt)} target="_blank" rel="noreferrer" style={{ fontSize: '12px', color: '#3b82f6', overflowWrap: 'anywhere' }}>
                  Attached: {receipt.split('/').pop()}
                </a>
              )}
            </>
          )}
        </>
      )}

      {step === 'PRICING' && (
        <div style={gridStyle}>
          {values.tpcPurchasePrice !== undefined && text('tpcPurchasePrice', 'Manufacturer purchase price (₹)', 'number')}
          {values.tpcCorrects !== true && text('misFinalPrice', 'Final provided price (₹)', 'number')}
        </div>
      )}

      {(step === 'DOC_CHECK' || step === 'SUBMISSION') && (
        <Field label={step === 'DOC_CHECK' ? 'What did you check? (required)' : 'What was revised on the portal? (required)'}>
          <textarea value={form.remarks} maxLength={1000} onChange={set('remarks')} style={{ ...inputStyle, minHeight: '60px', resize: 'vertical' }} />
        </Field>
      )}

      {step === 'OUTCOME' && (
        <div style={gridStyle}>
          <Field label="Outcome">
            <select value={form.outcome} onChange={set('outcome')} style={inputStyle}>
              <option value="Won">Won</option>
              <option value="Lost">Lost</option>
            </select>
          </Field>
          {form.outcome === 'Lost' && text('lossReason', 'Reason for loss')}
        </div>
      )}

      {documents && documentTools}

      <div style={rowStyle}>
        <button type="button" className="btn btn-primary" style={iconButton} disabled={busy || (documents && !correction.filesChanged)} onClick={submit}>
          {busy ? <Loader2 size={13} className="animate-spin" /> : <CheckCircle2 size={13} />}
          {toChecker ? `Send to ${info.checkedBy} for checking` : 'Finish correction'}
        </button>
        {documents && !correction.filesChanged && (
          <span style={{ fontSize: '12px', color: 'var(--text-muted)' }}>Generate the corrected document first.</span>
        )}
      </div>
    </div>
  );
}

/** The usual checker approves the correction or sends it back to the owner. */
function CheckPanel({ step, correction, busy, send, tenderId, getDocUrl, showToast }: PartProps) {
  const values = correction.values || {};
  const [comment, setComment] = useState('');
  const [compliance, setCompliance] = useState('ALL COMPLY');
  const [files, setFiles] = useState<Record<string, File | undefined>>({});
  const [finalPrice, setFinalPrice] = useState(textOf(values.misFinalPrice));
  const receipt = step === 'EMD' ? textOf(values.emdReceiptDocPath) : '';
  const fileFields: Array<[string, string, string]> = [['pdfFile', 'PDF', '.pdf'], ['docxFile', 'Word', '.docx'], ['xlsxFile', 'Excel', '.xlsx']];

  const decide = async (decision: 'APPROVE' | 'REJECT') => {
    if (decision === 'REJECT' && !comment.trim()) {
      showToast('Please write what is still wrong.', 'error');
      return;
    }
    const body: Record<string, unknown> = { decision, comment: comment.trim() };
    if (decision === 'APPROVE' && step === 'TECH_SPEC') {
      body.complianceType = compliance;
      const chosen = fileFields.filter(([key]) => files[key]);
      if (compliance !== 'ALL COMPLY' && chosen.length > 0) {
        if (chosen.length < fileFields.length) {
          showToast('Upload all three files: PDF, Word and Excel.', 'error');
          return;
        }
        const data = new FormData();
        fileFields.forEach(([key]) => data.append(key, files[key] as File));
        if (!(await send(`/${correction.id}/spec-files`, data))) return;
      }
    }
    if (decision === 'APPROVE' && step === 'PRICING') body.misFinalPrice = finalPrice.trim();
    await send(`/${correction.id}/review`, body);
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '10px' }}>
      <div>
        <span style={labelStyle}>What changed (sent by {correction.submittedBy})</span>
        <ChangeList changes={correction.changes} />
      </div>
      {step === 'TECH_SPEC' && (
        <>
          <div style={rowStyle}>
            {[['pdf', 'View PDF'], ['docx', 'Word'], ['xlsx', 'Excel']].map(([ext, label]) => (
              <a key={ext} href={getDocUrl(`/documents/${tenderId}/Combined_Technical_Data_Sheet.${ext}`)} target="_blank" rel="noreferrer" className="btn btn-secondary" style={{ ...iconButton, textDecoration: 'none' }}>{label}</a>
            ))}
          </div>
          <Field label="Clearance">
            <select value={compliance} onChange={e => setCompliance(e.target.value)} style={inputStyle}>
              <option value="ALL COMPLY">All Comply</option>
              <option value="COMPLY WITH DEVIATIONS">Comply with deviations</option>
            </select>
          </Field>
          {compliance !== 'ALL COMPLY' && (
            <div style={gridStyle}>
              {fileFields.map(([key, label, accept]) => (
                <Field key={key} label={`Replacement ${label}`}>
                  <input type="file" accept={accept} style={{ fontSize: '12px', color: 'var(--text-primary)', maxWidth: '100%' }} onChange={e => { const file = e.target.files?.[0]; setFiles(prev => ({ ...prev, [key]: file })); }} />
                </Field>
              ))}
            </div>
          )}
        </>
      )}
      {receipt && (
        <a href={getDocUrl(receipt)} target="_blank" rel="noreferrer" style={{ fontSize: '12px', color: '#3b82f6', overflowWrap: 'anywhere' }}>Payment receipt: {receipt.split('/').pop()}</a>
      )}
      {step === 'PRICING' && (
        <Field label="Final provided price (₹): change it here if the new price needs it">
          <input type="number" min={0} step="any" value={finalPrice} onChange={e => setFinalPrice(e.target.value)} style={inputStyle} />
        </Field>
      )}
      <Field label="Comment (needed to send back)">
        <input type="text" value={comment} maxLength={1000} onChange={e => setComment(e.target.value)} style={inputStyle} />
      </Field>
      <div style={rowStyle}>
        <button type="button" className="btn btn-primary" style={{ ...iconButton, background: '#10b981', borderColor: '#10b981' }} disabled={busy} onClick={() => decide('APPROVE')}>
          {busy ? <Loader2 size={13} className="animate-spin" /> : <CheckCircle2 size={13} />} Approve correction
        </button>
        <button type="button" className="btn btn-secondary" style={{ ...iconButton, color: '#ef4444' }} disabled={busy} onClick={() => decide('REJECT')}>
          <XCircle size={13} /> Send back
        </button>
      </div>
    </div>
  );
}
