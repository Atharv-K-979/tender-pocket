import { proxyToBackend } from '@/lib/backendProxy';

export async function POST(
  request: Request,
  { params }: { params: Promise<{ requestId: string }> }
) {
  const { requestId } = await params;
  return proxyToBackend(request, `/api/tenders/cancel-requests/${encodeURIComponent(requestId)}/withdraw`);
}
