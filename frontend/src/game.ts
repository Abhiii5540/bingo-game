export interface Session {
  code: string;
  token: string;
}

export interface Player {
  id: string;
  name: string;
  bot: boolean;
  ready: boolean;
  completedLines: number;
}

export interface Room {
  code: string;
  revision: number;
  solo: boolean;
  status: 'LOBBY' | 'PLAYING' | 'FINISHED';
  players: Player[];
  you: { id: string; board: number[] };
  currentPlayerId: string | null;
  calledNumbers: number[];
  winnerIds: string[];
  finishReason: 'BINGO' | 'FORFEIT' | null;
}

export interface Entry {
  token: string;
  room: Room;
}

export const NUMBERS = Array.from({ length: 25 }, (_, index) => index + 1);
export const LETTERS = ['B', 'I', 'N', 'G', 'O'];

export class ApiError extends Error {
  constructor(message: string, readonly status: number) {
    super(message);
  }
}

async function request<T>(path: string, options: {
  token?: string;
  body?: unknown;
  method?: 'GET' | 'POST';
  signal?: AbortSignal;
} = {}): Promise<T> {
  const headers: Record<string, string> = {};
  if (options.token) headers.Authorization = `Bearer ${options.token}`;
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';

  let response: Response;
  try {
    response = await fetch(path, {
      method: options.method ?? 'GET',
      headers,
      body: JSON.stringify(options.body),
      signal: options.signal,
    });
  } catch (error) {
    if (options.signal?.aborted) throw error;
    throw new ApiError('Could not reach the game server. Try again in a moment.', 0);
  }

  if (response.status === 204) return undefined as T;
  const data = await response.json().catch((): unknown => undefined);
  if (!response.ok || !data) {
    const message = typeof data === 'object' && data && 'message' in data && typeof data.message === 'string'
      ? data.message
      : 'The game server could not complete that request. Try again in a moment.';
    throw new ApiError(message, response.status);
  }
  return data;
}

export const api = {
  create: (name: string, solo: boolean) => request<Entry>('/api/rooms', { method: 'POST', body: { name, solo } }),
  join: (code: string, name: string) =>
    request<Entry>(`/api/rooms/${code}/join`, { method: 'POST', body: { name } }),
  room: ({ code, token }: Session, signal?: AbortSignal) =>
    request<Room>(`/api/rooms/${code}`, { token, signal }),
  ready: ({ code, token }: Session, ready: boolean, board: number[]) =>
    request<Room>(`/api/rooms/${code}/ready`, { token, method: 'POST', body: { ready, board } }),
  call: ({ code, token }: Session, number: number) =>
    request<Room>(`/api/rooms/${code}/call`, { token, method: 'POST', body: { number } }),
  leave: ({ code, token }: Session) =>
    request<void>(`/api/rooms/${code}/leave`, { token, method: 'POST' }),
};

export function roomCode(input: string): string | null {
  const value = input.trim();
  const pattern = /^[a-z0-9]{6,7}$/i;
  let code = value;
  if (!pattern.test(value)) {
    try {
      code = new URL(value, window.location.origin).searchParams.get('room') ?? '';
    } catch {
      return null;
    }
  }
  return pattern.test(code) ? code.toUpperCase() : null;
}

export function inviteUrl(code: string): string {
  const url = new URL(window.location.pathname, window.location.origin);
  url.searchParams.set('room', code);
  return url.toString();
}

function storageKey(session: Session): string {
  return `bingo-club:draft:${session.token}`;
}

export function readSession(code: string | null): Session | null {
  if (!code) return null;
  const token = sessionStorage.getItem(`bingo-club:room:${code}`);
  return token ? { code, token } : null;
}

export function storeSession(session: Session) {
  sessionStorage.setItem(`bingo-club:room:${session.code}`, session.token);
}

export function forgetSession(session: Session) {
  sessionStorage.removeItem(`bingo-club:room:${session.code}`);
  sessionStorage.removeItem(storageKey(session));
}

export function readDraft(session: Session): number[] {
  const blank = NUMBERS.map(() => 0);
  try {
    const draft = JSON.parse(sessionStorage.getItem(storageKey(session)) ?? 'null');
    if (!Array.isArray(draft) || draft.length !== NUMBERS.length) return blank;
    const used = new Set<number>();
    return draft.map((number: unknown) => {
      if (typeof number !== 'number' || !NUMBERS.includes(number) || used.has(number)) return 0;
      used.add(number);
      return number;
    });
  } catch {
    return blank;
  }
}

export function saveDraft(session: Session, draft: number[]) {
  sessionStorage.setItem(storageKey(session), JSON.stringify(draft));
}

export function shuffledBoard(): number[] {
  const board = [...NUMBERS];
  for (let index = board.length - 1; index > 0; index--) {
    const other = Math.floor(Math.random() * (index + 1));
    [board[index], board[other]] = [board[other]!, board[index]!];
  }
  return board;
}
