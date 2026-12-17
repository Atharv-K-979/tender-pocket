/**
 * Generated bid packages and technical specification sheets keep every version. The newest one keeps
 * the usual file names (Bid_Documents_<id>.* and Combined_Technical_Data_Sheet.*); each earlier one is
 * kept as Bid_Documents_<id>_vN.* or Combined_Technical_Data_Sheet_vN.* and listed in downloaded_docs.
 */

export type GeneratedDocKind = 'bid' | 'spec';

export interface DocVersionFile {
  label: string;
  filename: string;
  local_path: string;
}

export interface DocVersion {
  version: number;
  created: string;
  files: DocVersionFile[];
}

/** The parts of a tender this file reads. */
export interface TenderWithDocs {
  id?: string | number | null;
  downloaded_docs?: unknown;
  downloadedDocs?: unknown;
}

type DocEntry = Record<string, unknown>;

function parseDocs(tender: TenderWithDocs | null | undefined): DocEntry[] {
  if (!tender) return [];
  const raw = tender.downloaded_docs ?? tender.downloadedDocs;
  if (Array.isArray(raw)) return raw as DocEntry[];
  if (typeof raw !== 'string' || !raw.trim()) return [];
  try {
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

function keptPrefix(tender: TenderWithDocs | null | undefined, kind: GeneratedDocKind): string {
  return kind === 'bid' ? `bid_documents_${String(tender?.id ?? '')}_v` : 'combined_technical_data_sheet_v';
}

function fileLabel(filename: string): string {
  const ext = filename.split('.').pop()?.toLowerCase() || '';
  if (ext === 'pdf') return 'PDF';
  if (ext === 'docx' || ext === 'doc') return 'Word';
  if (ext === 'xlsx' || ext === 'xls') return 'Excel';
  return ext.toUpperCase();
}

/** Earlier (kept) versions, newest first, and the number of the current version. */
export function listDocumentVersions(tender: TenderWithDocs | null | undefined, kind: GeneratedDocKind): { current: number; earlier: DocVersion[] } {
  const prefix = keptPrefix(tender, kind);
  const byVersion = new Map<number, DocVersion>();
  for (const d of parseDocs(tender)) {
    const filename = d && typeof d.filename === 'string' ? d.filename : '';
    const lower = filename.toLowerCase();
    if (!lower.startsWith(prefix)) continue;
    const n = parseInt(lower.slice(prefix.length), 10);
    if (!Number.isFinite(n) || n <= 0) continue;
    const entry = byVersion.get(n) || { version: n, created: String(d.created_date || ''), files: [] };
    entry.files.push({ label: fileLabel(filename), filename, local_path: String(d.local_path || `/documents/${tender?.id ?? ''}/${filename}`) });
    byVersion.set(n, entry);
  }
  const earlier = Array.from(byVersion.values()).sort((a, b) => b.version - a.version);
  const highest = earlier.length ? earlier[0].version : 0;
  return { current: highest + 1, earlier };
}
