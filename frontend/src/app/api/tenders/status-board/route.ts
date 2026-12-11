import { proxyToBackend } from '@/lib/backendProxy';

/** The Status page: card counts and one page of tenders. The query (card, filters, sort, page) is passed on. */
export async function GET(request: Request) {
  const { search } = new URL(request.url);
  return proxyToBackend(request, `/api/tenders/status-board${search}`);
}
