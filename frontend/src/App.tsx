import { useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { api, forgetSession, inviteUrl, LETTERS, readSession, roomCode, storeSession } from './game';
import type { Entry, Room, Session } from './game';
import { RoomView } from './Room';

interface ActiveRoom {
  session: Session;
  room?: Room;
}

function initialRoomCode() {
  return roomCode(new URLSearchParams(window.location.search).get('room') ?? '');
}

export function App() {
  const [invite, setInvite] = useState(initialRoomCode);
  const [active, setActive] = useState<ActiveRoom | null>(() => {
    const session = readSession(initialRoomCode());
    return session ? { session } : null;
  });
  const [homeNotice, setHomeNotice] = useState('');
  const [showRules, setShowRules] = useState(false);
  const [showInvite, setShowInvite] = useState(false);

  function enterRoom({ token, room }: Entry) {
    const session = { code: room.code, token };
    storeSession(session);
    setHomeNotice('');
    setActive({ session, room });
    window.history.replaceState(null, '', inviteUrl(room.code));
  }

  function goHome(session: Session, mode: 'keep' | 'forget' | 'expired') {
    setShowInvite(false);
    setActive(null);
    if (mode !== 'keep') forgetSession(session);
    if (mode === 'expired') {
      setInvite(session.code);
      setHomeNotice('This session has ended. You can try joining again or create a new room.');
      return;
    }
    setInvite(null);
    setHomeNotice('');
    window.history.replaceState(null, '', window.location.pathname);
  }

  return (
    <div className="app">
      <header className="site-header shell">
        <div className="brand">
          <span className="brand-mark" aria-hidden="true">B</span>
          <span>Bingo Club</span>
        </div>
        <div className="header-actions">
          {active && <button className="button button-secondary invite-trigger" onClick={() => setShowInvite(true)}>
            Invite friends
          </button>}
          <button className="button button-quiet rules-trigger" onClick={() => setShowRules(true)}>
            <span className="question-mark" aria-hidden="true">?</span>
            How to play
          </button>
        </div>
      </header>
      {active ? (
        <RoomView
          key={active.session.token}
          session={active.session}
          initialRoom={active.room}
          onInvite={() => setShowInvite(true)}
          onHome={(mode) => goHome(active.session, mode)}
        />
      ) : <Home key={invite ?? 'home'} invite={invite} notice={homeNotice} onEnter={enterRoom} />}
      <footer className="site-footer shell">
        <span>2–8 players</span><span>5×5 boards</span><span>Private rooms</span>
      </footer>
      {showRules && <RulesDialog onClose={() => setShowRules(false)} />}
      {showInvite && active && <InviteDialog code={active.session.code} onClose={() => setShowInvite(false)} />}
    </div>
  );
}

function Home({ invite, notice, onEnter }: {
  invite: string | null;
  notice: string;
  onEnter: (entry: Entry) => void;
}) {
  const [mode, setMode] = useState<'create' | 'join'>(invite ? 'join' : 'create');
  const [name, setName] = useState('');
  const [inviteInput, setInviteInput] = useState(invite ?? '');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    const displayName = name.trim();
    const code = roomCode(inviteInput);
    if (!displayName) {
      setError('Enter a name to play.');
      return;
    }
    if (mode === 'join' && !code) {
      setError('Enter a six-character room code or paste an invite link.');
      return;
    }

    setBusy(true);
    setError('');
    try {
      if (mode === 'join' && code) {
        const session = readSession(code);
        if (session) {
          try {
            onEnter({ token: session.token, room: await api.room(session) });
            return;
          } catch (error) {
            if (typeof error !== 'object' || !error || !('status' in error)
              || ![401, 403, 404].includes(Number(error.status))) throw error;
            forgetSession(session);
          }
        }
        onEnter(await api.join(code, displayName));
      } else {
        onEnter(await api.create(displayName));
      }
    } catch (error) {
      setError(error instanceof Error ? error.message : 'Something went wrong. Try again.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="home shell">
      <div className="home-intro">
        <h1>Bingo<br />with <em>friends.</em></h1>
        <p className="home-description">The pen-and-paper game you played at school. Grab an invite link and play a round together.</p>
        <div className="entry-card">
          <div className="entry-switch" role="group" aria-label="Room options">
            <button type="button" className={mode === 'create' ? 'selected' : ''} aria-pressed={mode === 'create'} disabled={busy} onClick={() => {
              setMode('create');
              setError('');
            }}>Host a room</button>
            <button type="button" className={mode === 'join' ? 'selected' : ''} aria-pressed={mode === 'join'} disabled={busy} onClick={() => {
              setMode('join');
              setError('');
            }}>Join a room</button>
          </div>
          {notice && <p className="notice" role="status">{notice}</p>}
          <form onSubmit={submit} className="entry-form">
            <label className="field">
              <span>Your name</span>
              <input autoComplete="nickname" placeholder="e.g. Alex" maxLength={24} required value={name} onChange={(event) => setName(event.target.value)} />
            </label>
            {mode === 'join' && <label className="field">
              <span>Room code or invite link</span>
              <input autoCapitalize="characters" spellCheck={false} placeholder="e.g. BNG123" maxLength={300} required value={inviteInput} onChange={(event) => setInviteInput(event.target.value)} />
            </label>}
            {error && <p className="error-message" role="alert">{error}</p>}
            <button className="button button-primary enter-button" disabled={busy}>
              {busy ? (mode === 'create' ? 'Creating room…' : 'Joining room…') : (mode === 'create' ? 'Create room' : 'Join room')}
              <span aria-hidden="true">→</span>
            </button>
          </form>
        </div>
      </div>
      <div className="home-visual" aria-hidden="true">
        <div className="board-shadow"></div>
        <div className="preview-paper">
          <div className="preview-tape"></div>
          <div className="preview-letters">
            {LETTERS.map((letter, index) => <span className={index === 0 ? 'earned' : ''} key={letter}>{letter}</span>)}
          </div>
          <div className="preview-grid">
            {[13, 4, 22, 19, 11, 8, 17, 2, 24, 6, 25, 9, 15, 5, 12, 3, 20, 23, 10, 18, 16, 1, 7, 21, 14].map((number) => (
              <span key={number} className={[8, 17, 2, 24, 6, 12, 23].includes(number) ? 'preview-marked' : ''}>{number}</span>
            ))}
          </div>
        </div>
        <div className="preview-note"><strong>Five lines</strong><span>to win!</span></div>
      </div>
    </main>
  );
}

function Dialog({ title, onClose, children }: { title: string; onClose: () => void; children: ReactNode }) {
  const activate = (dialog: HTMLDialogElement | null) => {
    if (dialog && !dialog.open) dialog.showModal();
  };
  return (
    <dialog ref={activate} aria-label={title} className="dialog" onClose={onClose} onClick={(event) => {
      if (event.target === event.currentTarget) onClose();
    }}>
      <div className="dialog-content">
        <div className="dialog-heading">
          <h2>{title}</h2>
          <button className="button dialog-close" type="button" onClick={onClose} aria-label="Close dialog">×</button>
        </div>
        {children}
      </div>
    </dialog>
  );
}

function RulesDialog({ onClose }: { onClose: () => void }) {
  return (
    <Dialog title="How to play" onClose={onClose}>
      <ol className="rule-list">
        <li>Fill your private 5×5 board with 1–25, or shuffle it. Every square has a number.</li>
        <li>When everyone is ready, take turns calling any number on your board that hasn’t been called.</li>
        <li>Called numbers are crossed off on all boards. Every completed row, column, or main diagonal earns a letter.</li>
        <li>Finish five lines to win. If several players finish on the same call, they share the win.</li>
      </ol>
    </Dialog>
  );
}

function InviteDialog({ code, onClose }: { code: string; onClose: () => void }) {
  const link = inviteUrl(code);
  const input = useRef<HTMLInputElement>(null);
  const [copyStatus, setCopyStatus] = useState('');

  async function copy() {
    try {
      await navigator.clipboard.writeText(link);
      setCopyStatus('Invite link copied.');
    } catch {
      input.current?.focus();
      input.current?.select();
      setCopyStatus('Select and copy the link.');
    }
  }

  return (
    <Dialog title="Invite friends" onClose={onClose}>
      <p>Share this link or give friends the room code <strong className="room-code-inline">{code}</strong>.</p>
      <label className="field invite-field">
        <span>Invite link</span>
        <input ref={input} value={link} readOnly onFocus={(event) => event.target.select()} />
      </label>
      <button className="button button-primary" type="button" onClick={copy}>Copy invite link</button>
      <p className="copy-status" role="status">{copyStatus}</p>
    </Dialog>
  );
}
