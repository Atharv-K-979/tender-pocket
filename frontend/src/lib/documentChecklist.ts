/**
 * The general tender checklist ("Tender Check List" sheet): the documents a bid usually needs. The
 * Tender Executive marks each one as attached (Yes) or not (No) before the MIS Team verifies the
 * documents in Step 5 Track B.
 *
 * The list is fixed. The same list, in the same order, is in the backend
 * (com.tenderpocket.utils.TenderDocumentChecklist); a backend test compares the two.
 */

export type ChecklistAnswer = 'Yes' | 'No';

/** Item key -> answer. A document without an answer has no entry. */
export type ChecklistAnswers = Record<string, ChecklistAnswer>;

export const DOCUMENT_CHECKLIST: { key: string; name: string }[] = [
  { key: 'experience', name: 'Experience (Past supplies statement and PO copies)' },
  { key: 'past_performance', name: 'Past Performance (Installation reports / Performance satisfactory / Tax Invoice)' },
  { key: 'turnover_statements', name: 'CA certified Turnover statements last 3 years' },
  { key: 'balance_sheet', name: 'Balance sheet last 3 years' },
  { key: 'profit_loss_statement', name: 'Profit loss statement last 3 years' },
  { key: 'trading_statement', name: 'Trading statement last 3 years' },
  { key: 'itr', name: 'ITR last 3 years' },
  { key: 'gst_registration', name: 'GST Registration Certificate' },
  { key: 'pan_card', name: 'PAN Card' },
  { key: 'solvency_certificate', name: 'Solvency Certificate' },
  { key: 'mandate_form', name: 'Mandate form with cancelled cheque' },
  { key: 'partnership_deed', name: 'Partnership deed / COI (if applicable)' },
  { key: 'power_of_attorney', name: 'Power of Attorney' },
  { key: 'msme_nsic', name: 'MSME & NSIC' },
  { key: 'gst_returns', name: 'GSTR-3B / GSTR-1 (Last 3 months)' },
  { key: 'bidder_information', name: 'Bidder Information' },
  { key: 'oem_declaration', name: 'OEM / Manufacturer Declaration' },
  { key: 'bid_form', name: 'Bid form' },
  { key: 'bid_security_declaration', name: 'Bid Security Declaration Form' },
  { key: 'terms_acceptance_declaration', name: 'Declaration for Acceptance of Tender Terms and Conditions' },
  { key: 'spare_parts_declaration', name: 'Declaration for Availability of Spare Parts up to 10 Years' },
  { key: 'warranty_undertaking', name: 'Undertaking for warranty period' },
  { key: 'price_declaration', name: 'Price Declaration' },
  { key: 'demonstration_declaration', name: 'Declaration for Demonstration' },
  { key: 'non_blacklisting_declaration', name: 'Declaration for Non-Blacklisting / Debarring' },
  { key: 'financial_standing_declaration', name: 'Declaration for Financial Standing' },
  { key: 'country_of_origin_declaration', name: 'Declaration for Certificate of Country of Origin' },
  { key: 'local_content_declaration', name: 'Declaration for Certificate of Local content' },
  { key: 'escalation_matrix', name: 'Escalation matrix' },
  { key: 'service_centre', name: 'Service centre with proof' },
  { key: 'non_blacklisting_affidavit', name: 'Notarized Affidavit for Non-Blacklisting / Debarring' },
  { key: 'not_under_liquidation', name: 'Not under Liquidation and insolvency' },
  { key: 'terms_acceptance', name: 'Acceptance of Terms and conditions' },
  { key: 'non_conviction_certificate', name: 'Non conviction Certificate' },
  { key: 'lowest_rate_quoted', name: 'Lowest rate quoted' },
  { key: 'other_specific_requirement', name: 'Any Other Specific Requirement in Tender/Tender Format/Annexure' },
  { key: 'technical_compliance_sheet', name: 'Technical compliance data sheet' },
  { key: 'catalogue_brochure', name: 'Catalogue / Brochure' },
  { key: 'quality_certificates', name: 'Quality Certificates & Test reports' },
  { key: 'emd_receipt', name: 'EMD (Earnest Money Deposit) receipt' },
  { key: 'emd_exemption_letter', name: 'EMD (Earnest Money Deposit) Exemption letter' },
  { key: 'signed_tender_document', name: 'Signed copy of tender document' },
  { key: 'others', name: 'Others' },
];

/** The answers stored on a tender (tender.document_checklist, JSON text). Anything unreadable counts as not answered. */
export function parseChecklist(stored: string | null | undefined): ChecklistAnswers {
  const answers: ChecklistAnswers = {};
  if (!stored) return answers;
  let raw: unknown;
  try {
    raw = JSON.parse(stored);
  } catch {
    return answers;
  }
  if (!raw || typeof raw !== 'object') return answers;
  for (const item of DOCUMENT_CHECKLIST) {
    const value = (raw as Record<string, unknown>)[item.key];
    if (value === 'Yes' || value === 'No') answers[item.key] = value;
  }
  return answers;
}

export function checklistCounts(answers: ChecklistAnswers): { yes: number; no: number; answered: number; total: number } {
  let yes = 0;
  let no = 0;
  for (const item of DOCUMENT_CHECKLIST) {
    if (answers[item.key] === 'Yes') yes++;
    else if (answers[item.key] === 'No') no++;
  }
  return { yes, no, answered: yes + no, total: DOCUMENT_CHECKLIST.length };
}

/** True when every document is marked Yes or No. */
export function isChecklistComplete(answers: ChecklistAnswers): boolean {
  return checklistCounts(answers).answered === DOCUMENT_CHECKLIST.length;
}

/** The same answer for every document ("Yes to all" / "No to all"). */
export function allAnswered(answer: ChecklistAnswer): ChecklistAnswers {
  const answers: ChecklistAnswers = {};
  for (const item of DOCUMENT_CHECKLIST) answers[item.key] = answer;
  return answers;
}

export function sameAnswers(a: ChecklistAnswers, b: ChecklistAnswers): boolean {
  return DOCUMENT_CHECKLIST.every(item => a[item.key] === b[item.key]);
}
