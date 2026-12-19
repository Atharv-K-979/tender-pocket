import { proxyToBackend } from '@/lib/backendProxy';

type Context = { params: Promise<{ id: string; action?: string[] }> };

/** Every "Reopen for correction" call of a tender goes to the same path on the backend. */
async function forward(request: Request, { params }: Context) {
  const { id, action = [] } = await params;
  const path = ['', ...action.map(encodeURIComponent)].join('/');
  return proxyToBackend(request, `/api/tenders/${encodeURIComponent(id)}/corrections${path}`);
}

export const GET = forward;
export const POST = forward;
