/**
 * A cancelled tender is tagged "Skipped": no further work on it until Admin brings it back.
 * The backend refuses such changes itself; Next.js routes that write files before they reach the
 * backend check here first.
 */

export const SKIPPED_STATUS = 'Skipped';

export const SKIPPED_TENDER_ERROR = 'This tender is cancelled (tagged Skipped). Only Admin can bring it back before any further work.';

export function isSkippedTender(tender: { status?: unknown } | null | undefined): boolean {
  return String(tender?.status || '').trim().toLowerCase() === 'skipped';
}

/** Reads the tender from the backend with the caller's login; false when it cannot be read. */
export async function isTenderSkippedOnBackend(request: Request, id: string, token?: string | null): Promise<boolean> {
  const backendUrl = process.env.BACKEND_URL || 'http://localhost:8090';
  try {
    const headers: Record<string, string> = { Accept: 'application/json' };
    const auth = request.headers.get('authorization') || (token ? `Bearer ${token}` : null);
    if (auth) headers['authorization'] = auth;
    const res = await fetch(`${backendUrl}/api/tenders/${encodeURIComponent(id)}`, { headers, cache: 'no-store' });
    if (!res.ok) return false;
    const data = await res.json();
    return isSkippedTender(data?.tender || data);
  } catch {
    return false;
  }
}
