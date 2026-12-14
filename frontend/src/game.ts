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

export type TurnSeconds = 0 | 15 | 30 | 60;
export type Difficulty = 'EASY' | 'NORMAL' | 'HARD';

export interface RoomSettings {
  turnSeconds: TurnSeconds;
  difficulty: Difficulty;
}

export interface LeaderboardEntry {
  name: string;
  points: number;
}

export interface Room extends RoomSettings {
  code: string;
  revision: number;
  round: number;
  hostId: string;
  solo: boolean;
  status: 'LOBBY' | 'PLAYING' | 'FINISHED';
  players: Player[];
  you: { id: string; board: number[] };
  currentPlayerId: string | null;
  turnDeadline: number | null;
  calledNumbers: number[];
  lastCallAutomatic: boolean;
  winnerIds: string[];
  winnerNames: string[];
  finishReason: 'BINGO' | 'FORFEIT' | null;
}

export interface Entry {
  token: string;
  room: Room;
}

export const NUMBERS = Array.from({ length: 25 }, (_, index) => index + 1);
export const LETTERS = ['B', 'I', 'N', 'G', 'O'];

let temporaryPlayerKey: string | undefined;

function profileKey() {
  const storageKey = 'bingo-club:player-key';
  try {
    const stored = localStorage.getItem(storageKey);
    if (stored && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(stored)) return stored;
  } catch {
    // A blocked browser storage policy can still support a profile until reload.
  }
  if (!temporaryPlayerKey) {
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6]! & 0x0f) | 0x40;
    bytes[8] = (bytes[8]! & 0x3f) | 0x80;
    const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('');
    temporaryPlayerKey = `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
  }
  try {
    localStorage.setItem(storageKey, temporaryPlayerKey);
  } catch {
    // Continue with the in-memory key when browser storage is blocked.
  }
  return temporaryPlayerKey;
}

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
  create: (name: string, solo: boolean) => request<Entry>('/api/rooms', { method: 'POST', body: { name, solo, playerKey: profileKey() } }),
  join: (code: string, name: string) =>
    request<Entry>(`/api/rooms/${code}/join`, { method: 'POST', body: { name, playerKey: profileKey() } }),
  room: ({ code, token }: Session, signal?: AbortSignal) =>
    request<Room>(`/api/rooms/${code}`, { token, signal }),
  ready: ({ code, token }: Session, ready: boolean, board: number[]) =>
    request<Room>(`/api/rooms/${code}/ready`, { token, method: 'POST', body: { ready, board } }),
  call: ({ code, token }: Session, number: number) =>
    request<Room>(`/api/rooms/${code}/call`, { token, method: 'POST', body: { number } }),
  settings: ({ code, token }: Session, options: RoomSettings) =>
    request<Room>(`/api/rooms/${code}/settings`, { token, method: 'POST', body: options }),
  rematch: ({ code, token }: Session) =>
    request<Room>(`/api/rooms/${code}/rematch`, { token, method: 'POST' }),
  leave: ({ code, token }: Session) =>
    request<void>(`/api/rooms/${code}/leave`, { token, method: 'POST' }),
  leaderboard: (signal: AbortSignal) => request<LeaderboardEntry[]>('/api/leaderboard', { signal }),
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

export function readDraft(session: Session, round: number): number[] | undefined {
  try {
    const saved = JSON.parse(sessionStorage.getItem(storageKey(session)) ?? 'null');
    const draft = Array.isArray(saved) && round === 1 ? saved : saved?.round === round ? saved.board : null;
    if (!Array.isArray(draft) || draft.length !== NUMBERS.length) return undefined;
    const used = new Set<number>();
    return draft.map((number: unknown) => {
      if (typeof number !== 'number' || !NUMBERS.includes(number) || used.has(number)) return 0;
      used.add(number);
      return number;
    });
  } catch {
    return undefined;
  }
}

export function saveDraft(session: Session, round: number, board: number[]) {
  sessionStorage.setItem(storageKey(session), JSON.stringify({ round, board }));
}

export function shuffledBoard(): number[] {
  const board = [...NUMBERS];
  for (let index = board.length - 1; index > 0; index--) {
    const other = Math.floor(Math.random() * (index + 1));
    [board[index], board[other]] = [board[other]!, board[index]!];
  }
  return board;
}
