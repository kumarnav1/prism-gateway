import { apiUrl } from '../../core/api-url';
import {
  ApiErrorBody,
  ChatCompletion,
  ChatCompletionChunk,
  ChatCompletionRequest,
  ChatUsage,
  PRISM_HEADERS,
  PrismHeaderName,
} from '../../core/models';

export interface ChatCallbacks {
  /** Called once with status + headers as soon as the response head arrives. */
  onResponse(status: number, headers: Partial<Record<PrismHeaderName, string>>, contentType: string): void;
  /** Streamed content delta (or the full content for non-streaming). */
  onContent(text: string): void;
  onUsage(usage: ChatUsage): void;
  /** Error object (HTTP error body or mid-stream `error` chunk). */
  onError(error: ApiErrorBody['error']): void;
}

/**
 * Calls POST /v1/chat/completions with native fetch (HttpClient cannot stream SSE incrementally).
 * Resolves when the response is fully consumed.
 */
export async function sendChat(
  key: string,
  body: ChatCompletionRequest,
  cb: ChatCallbacks,
  signal: AbortSignal,
): Promise<void> {
  const res = await fetch(apiUrl('/v1/chat/completions'), {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Accept: body.stream ? 'text/event-stream' : 'application/json',
      Authorization: `Bearer ${key}`,
    },
    body: JSON.stringify(body),
    signal,
  });

  const headers: Partial<Record<PrismHeaderName, string>> = {};
  for (const name of PRISM_HEADERS) {
    const v = res.headers.get(name);
    if (v !== null) headers[name] = v;
  }
  const contentType = res.headers.get('content-type') ?? '';
  cb.onResponse(res.status, headers, contentType);

  if (!res.ok) {
    cb.onError(await readError(res));
    return;
  }

  if (contentType.includes('text/event-stream') && res.body) {
    await readSse(res.body, cb);
    return;
  }

  const json = (await res.json()) as ChatCompletion;
  const content = json.choices?.[0]?.message?.content ?? '';
  cb.onContent(content);
  if (json.usage) cb.onUsage(json.usage);
}

async function readError(res: Response): Promise<ApiErrorBody['error']> {
  const text = await res.text();
  try {
    const parsed = JSON.parse(text) as Partial<ApiErrorBody>;
    if (parsed.error?.message) return parsed.error;
  } catch {
    /* not JSON */
  }
  return { message: text || res.statusText || `HTTP ${res.status}`, type: `http_${res.status}` };
}

/** Parses an SSE byte stream; handles lines split across chunks; stops on `data: [DONE]`. */
async function readSse(stream: ReadableStream<Uint8Array>, cb: ChatCallbacks): Promise<void> {
  const reader = stream.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  let done = false;

  const handleLine = (rawLine: string): void => {
    const line = rawLine.replace(/\r$/, '');
    if (!line.startsWith('data:')) return; // ignore comments, event:, id:, blank separators
    const payload = line.slice(5).trim();
    if (!payload) return;
    if (payload === '[DONE]') {
      done = true;
      return;
    }
    let chunk: ChatCompletionChunk;
    try {
      chunk = JSON.parse(payload) as ChatCompletionChunk;
    } catch {
      return; // ignore malformed chunk
    }
    if (chunk.error) {
      cb.onError(chunk.error);
      return;
    }
    const delta = chunk.choices?.[0]?.delta?.content;
    if (delta) cb.onContent(delta);
    if (chunk.usage) cb.onUsage(chunk.usage);
  };

  try {
    while (!done) {
      const { value, done: streamDone } = await reader.read();
      if (streamDone) break;
      buffer += decoder.decode(value, { stream: true });
      const lines = buffer.split('\n');
      buffer = lines.pop() ?? ''; // keep the trailing partial line
      for (const l of lines) {
        handleLine(l);
        if (done) break;
      }
    }
    if (!done) {
      buffer += decoder.decode();
      if (buffer) handleLine(buffer);
    }
  } finally {
    if (done) await reader.cancel().catch(() => undefined);
    reader.releaseLock();
  }
}
