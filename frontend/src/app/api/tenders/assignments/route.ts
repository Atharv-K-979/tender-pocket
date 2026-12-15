import { proxyToBackend } from '@/lib/backendProxy';

/** Work Summary: its numbers and one page (or the groups) of assignments. The query is passed on. */
export async function GET(request: Request) {
  const { search } = new URL(request.url);
  return proxyToBackend(request, `/api/tenders/assignments${search}`);
}
