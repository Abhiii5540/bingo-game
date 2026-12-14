import { useCallback, useEffect, useState } from 'react';
import { Client } from '@stomp/stompjs';
import { ApiError, api, LETTERS, NUMBERS, readDraft, saveDraft, shuffledBoard } from './game';
import type { Difficulty, Player, Room, RoomSettings, Session, TurnSeconds } from './game';
import { Dialog } from './Dialog';

interface RoomViewProps {
  session: Session;
  room?: Room;
  onSnapshot: (session: Session, room: Room) => void;
  onInvite: () => void;
  onExpired: (session: Session) => void;
  onHome: () => void;
  onLeaderboard: () => void;
  canShowResult: boolean;
  leaveError: string;
  leaving: boolean;
}

type Connection = 'connecting' | 'online' | 'reconnecting';

export function RoomView({ room, onSnapshot, ...props }: RoomViewProps) {
  const { session, onExpired, onHome } = props;
  const [connection, setConnection] = useState<Connection>('connecting');
  const [loadError, setLoadError] = useState('');
  const [retry, setRetry] = useState(0);
  const accept = useCallback((snapshot: Room) => {
    onSnapshot(session, snapshot);
    setLoadError('');
  }, [onSnapshot, session]);

  useEffect(() => {
    let disposed = false;
    const abort = new AbortController();
    const refresh = async () => {
      try {
        const snapshot = await api.room(session, abort.signal);
        if (!disposed) accept(snapshot);
      } catch (error) {
        if (disposed) return;
        if (error instanceof ApiError && [401, 403, 404].includes(error.status)) {
          onExpired(session);
        } else {
          setLoadError(error instanceof Error ? error.message : 'Could not load the room.');
        }
      }
    };
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const client = new Client({
      brokerURL: `${protocol}//${window.location.host}/ws`,
      reconnectDelay: 2500,
      connectionTimeout: 5000,
      onConnect: () => {
        if (disposed) return;
        client.subscribe(`/topic/rooms/${session.code}`, () => void refresh(), {
          Authorization: `Bearer ${session.token}`,
        });
        setConnection('online');
        void refresh();
      },
      onWebSocketClose: () => {
        if (!disposed) setConnection('reconnecting');
      },
      onWebSocketError: () => {
        if (!disposed) setConnection('reconnecting');
      },
      onStompError: () => {
        if (!disposed) setConnection('reconnecting');
      },
    });
    client.activate();
    void refresh();
    let checks = 0;
    const poll = window.setInterval(() => {
      checks++;
      if (!client.connected || checks % 5 === 0) void refresh();
    }, 2500);

    return () => {
      disposed = true;
      abort.abort();
      window.clearInterval(poll);
      void client.deactivate();
    };
  }, [accept, onExpired, retry, session]);

  if (!room) {
    return (
      <main className="shell room loading-room">
        <h1>Room {session.code}</h1>
        <p role="status">{loadError || 'Restoring your seat…'}</p>
        {loadError && <button className="button button-primary" onClick={() => {
          setLoadError('');
          setRetry((attempt) => attempt + 1);
        }}>Retry connection</button>}
        <button className="button button-quiet" onClick={onHome}>Back to home</button>
      </main>
    );
  }

  return <RoundView key={room.round} room={room} accept={accept} connection={connection} {...props} />;
}

interface RoundViewProps extends Omit<RoomViewProps, 'room' | 'onSnapshot'> {
  room: Room;
  accept: (snapshot: Room) => void;
  connection: Connection;
}

function RoundView({
  session, room, accept, connection, onInvite, onExpired, onHome, onLeaderboard, canShowResult, leaveError, leaving,
}: RoundViewProps) {
  const [draft, setDraft] = useState(() => readDraft(session, room.round)
    ?? (room.you.board.length ? room.you.board : NUMBERS.map(() => 0)));
  const [selected, setSelected] = useState(() => Math.max(0, draft.indexOf(0)));
  const [actionError, setActionError] = useState('');
  const [busy, setBusy] = useState(false);
  const [dismissedResult, setDismissedResult] = useState(false);

  function updateDraft(board: number[]) {
    setDraft(board);
    saveDraft(session, room.round, board);
  }

  function placeNumber(number: number) {
    const board = draft.map((cell, index) => index === selected ? number : cell);
    updateDraft(board);
    const next = board.findIndex((cell, index) => index > selected && cell === 0);
    const firstEmpty = board.indexOf(0);
    if (next !== -1 || firstEmpty !== -1) setSelected(next === -1 ? firstEmpty : next);
  }

  async function action(operation: () => Promise<Room>) {
    if (busy) return;
    setBusy(true);
    setActionError('');
    try {
      accept(await operation());
    } catch (error) {
      if (error instanceof ApiError && [401, 403, 404].includes(error.status)) {
        onExpired(session);
      } else {
        setActionError(error instanceof Error ? error.message : 'Could not complete that action.');
      }
    } finally {
      setBusy(false);
    }
  }

  const you = room.players.find((player) => player.id === room.you.id);
  if (!you) return null;

  const isLobby = room.status === 'LOBBY';
  const isPlaying = room.status === 'PLAYING';
  const isFinished = room.status === 'FINISHED';
  const isHost = room.hostId === you.id;
  const editing = isLobby && !you.ready;
  const yourTurn = isPlaying && room.currentPlayerId === you.id;
  const turnPlayer = room.players.find((player) => player.id === room.currentPlayerId);
  const marked = new Set(room.calledNumbers);
  const lastCall = room.calledNumbers.at(-1);
  const filledCount = draft.filter(Boolean).length;
  const displayBoard = editing ? draft : room.you.board;
  const winners = room.winnerNames?.length ? room.winnerNames
    : room.players.filter((player) => room.winnerIds.includes(player.id)).map((player) => player.name);
  const yourWin = room.winnerIds.includes(you.id);
  const winnerNames = new Intl.ListFormat('en').format(winners);
  const forfeit = room.finishReason === 'FORFEIT';
  const resultTitle = winners.length === 1 ? `${winnerNames} wins!`
    : winners.length > 1 ? `${winnerNames} win!` : 'Round complete';
  const resultDetails = forfeit ? 'The match ended by forfeit.'
    : winners.length > 1 ? 'The winners completed five lines on the same call.' : 'Five lines completed!';
  const title = isLobby ? (you.ready ? 'Board ready' : 'Set up your board')
    : isPlaying ? (yourTurn ? 'Your turn' : `${turnPlayer?.name ?? 'A player'}’s turn`)
    : forfeit ? (yourWin ? 'You win by forfeit' : 'Game ended by forfeit')
    : winners.length > 1 ? 'Shared BINGO!'
    : yourWin ? 'You got BINGO!' : 'BINGO!';
  const instructions = isLobby
    ? (you.ready ? 'Waiting for everyone to be ready.' : 'Choose a square, then a number, or shuffle your board.')
    : isPlaying
      ? (yourTurn ? 'Pick any uncalled number from your board.'
        : turnPlayer?.bot ? 'The computer is choosing its next number.' : 'Called numbers are crossed off automatically.')
      : forfeit ? 'The match ended when the other players left.'
      : winners.length > 1 ? `${winnerNames} share the win.`
      : yourWin ? 'You completed five lines.' : `${winnerNames} reached five lines first.`;

  function rematch() {
    void action(() => api.rematch(session));
  }

  return (
    <main className="room shell">
      <div className="room-topline">
        <p className="room-id">
          {room.solo ? 'Solo game' : <>Room <button type="button" className="room-code" onClick={onInvite} aria-label={`Show invite link for room ${room.code}`}>{room.code}</button></>}
          {room.round > 1 && <span className="round-label">Round {room.round}</span>}
        </p>
        <span className={`connection connection-${connection}`} role="status">
          {connection === 'online' ? 'Live' : connection === 'connecting' ? 'Connecting' : 'Reconnecting'}
        </span>
      </div>
      <div className="room-layout">
        <section className={isFinished ? 'game-panel game-finished' : 'game-panel'} aria-labelledby="game-title">
          <div className="game-heading">
            <div aria-live="polite">
              <h1 id="game-title">{title}</h1>
              <p>{instructions}</p>
            </div>
            {(lastCall || (isPlaying && room.turnDeadline)) && <div className="game-indicators">
              {isPlaying && room.turnDeadline && <TurnTimer deadline={room.turnDeadline} seconds={room.turnSeconds} />}
              {lastCall && <div className="last-call"><span>{room.lastCallAutomatic ? 'Auto call' : 'Last call'}</span><strong>{lastCall}</strong></div>}
            </div>}
          </div>
          <div className="board-container">
            <div className="game-letters" aria-label={`${you.completedLines} completed lines out of 5 needed`}>
              {LETTERS.map((letter, index) => <span key={letter} className={index < you.completedLines ? 'earned' : ''} aria-hidden="true">{letter}</span>)}
            </div>
            <div className="game-board" role="group" aria-label={editing ? 'Arrange your bingo board' : 'Your bingo board'}>
              {NUMBERS.map((position, index) => {
                const number = displayBoard[index] ?? 0;
                const isMarked = marked.has(number);
                const label = editing
                  ? `Row ${Math.floor(index / 5) + 1}, column ${index % 5 + 1}, ${number || 'empty'}`
                  : isMarked ? `Number ${number}, called` : yourTurn ? `Call ${number}` : `Number ${number}`;
                return (
                  <button
                    type="button"
                    key={position}
                    className={`board-cell${editing && selected === index ? ' cell-selected' : ''}${isMarked ? ' cell-marked' : ''}${isMarked && number === lastCall ? ' cell-latest' : ''}`}
                    aria-label={label}
                    aria-pressed={editing ? selected === index : undefined}
                    disabled={busy || (!editing && (!yourTurn || isMarked || !number))}
                    onClick={() => editing ? setSelected(index) : void action(() => api.call(session, number))}
                  ><span>{number || '·'}</span></button>
                );
              })}
              {!isLobby && <CompletedLines board={displayBoard} marked={marked} />}
            </div>
            <div className="board-caption">
              {isLobby ? (editing ? `${filledCount} of 25 squares filled` : 'Your arrangement is private')
                : `${you.completedLines} ${you.completedLines === 1 ? 'line' : 'lines'} completed`}
            </div>
          </div>
          {actionError && <p className="error-message action-error" role="alert">{actionError}</p>}
          {leaveError && <p className="error-message action-error" role="alert">{leaveError}</p>}
          {isLobby && <div className="game-buttons">
            {editing && <button className="button button-secondary" disabled={busy} onClick={() => {
              updateDraft(shuffledBoard());
              setSelected(0);
            }}>Shuffle board</button>}
            <button
              className={`button ${editing ? 'button-primary' : 'button-secondary'}`}
              type="button"
              disabled={busy || (editing && filledCount < NUMBERS.length)}
              onClick={() => {
                if (you.ready) updateDraft(room.you.board);
                void action(() => api.ready(session, editing, draft));
              }}
            >{editing ? 'Ready to play' : 'Edit board'}</button>
          </div>}
          {isFinished && (isHost ? <div className="game-buttons">
            <button className="button button-primary" type="button" disabled={busy || leaving} onClick={rematch}>Play Again</button>
          </div> : <p className="board-caption rematch-note">Waiting for the host to start another round.</p>)}
        </section>

        <aside className="room-sidebar">
          {editing && <section className="side-panel number-panel" aria-labelledby="numbers-title">
            <div className="side-heading">
              <h2 id="numbers-title">Pick a number</h2>
              <span>R{Math.floor(selected / 5) + 1} · C{selected % 5 + 1}</span>
            </div>
            <div className="number-palette" role="group" aria-label="Numbers to place">
              {NUMBERS.map((number) => (
                <button type="button" className="palette-number" key={number} aria-label={`Place ${number}`} disabled={busy || draft.includes(number)} onClick={() => placeNumber(number)}>{number}</button>
              ))}
            </div>
            <button className="button button-quiet clear-square" type="button" disabled={busy || !draft[selected]} onClick={() => {
              updateDraft(draft.map((cell, index) => index === selected ? 0 : cell));
            }}>Clear selected square</button>
          </section>}
          <Players players={room.players} room={room} />
          {isLobby && <Settings room={room} isHost={isHost} busy={busy} onChange={(settings) => {
            void action(() => api.settings(session, settings));
          }} />}
          {!isLobby && <section className="side-panel called-panel" aria-labelledby="called-title">
            <div className="side-heading">
              <h2 id="called-title">Called numbers</h2>
              <span>{room.calledNumbers.length} of 25</span>
            </div>
            <div className="called-numbers">
              {room.calledNumbers.length === 0 ? <p>The first call is up next.</p>
                : room.calledNumbers.map((number) => <span key={number} className={number === lastCall ? 'newest' : ''}>{number}</span>)}
            </div>
          </section>}
        </aside>
      </div>
      <div className="room-bottom">
        <button className="button button-quiet" type="button" disabled={busy || leaving} onClick={onHome}>
          <span aria-hidden="true">←</span> {leaving ? 'Leaving…' : isFinished ? 'Back to home' : 'Leave room'}
        </button>
      </div>
      {isFinished && canShowResult && !dismissedResult && <Dialog
        title={resultTitle}
        icon="🏆"
        dismissible={!busy}
        onClose={() => setDismissedResult(true)}
      >
        <p>{resultDetails}</p>
        {!isHost && <p>Waiting for the host to start another round.</p>}
        {actionError && <p className="error-message" role="alert">{actionError}</p>}
        <div className="dialog-actions result-actions">
          <button className="button button-quiet" type="button" disabled={busy} onClick={(event) => {
            setDismissedResult(true);
            event.currentTarget.closest('dialog')?.close();
            onLeaderboard();
          }}>Leaderboard</button>
          <button className="button button-secondary" type="button" disabled={busy} onClick={(event) => {
            event.currentTarget.closest('dialog')?.close();
          }}>View board</button>
          {isHost && <button className="button button-primary" type="button" disabled={busy} onClick={rematch}>Play Again</button>}
        </div>
      </Dialog>}
    </main>
  );
}

const turnLimits: TurnSeconds[] = [0, 15, 30, 60];
const difficulties: Difficulty[] = ['EASY', 'NORMAL', 'HARD'];

function Settings({ room, isHost, busy, onChange }: {
  room: Room;
  isHost: boolean;
  busy: boolean;
  onChange: (settings: RoomSettings) => void;
}) {
  return (
    <section className="side-panel settings-panel" aria-labelledby="settings-title">
      <div className="side-heading"><h2 id="settings-title">Match settings</h2></div>
      {isHost ? <div className="settings-fields">
        <label className="field">
          <span>Turn timer</span>
          <select value={room.turnSeconds} disabled={busy} onChange={(event) => {
            const turnSeconds = Number(event.currentTarget.value) as TurnSeconds;
            onChange({ turnSeconds, difficulty: room.difficulty });
          }}>
            {turnLimits.map((seconds) => (
              <option key={seconds} value={seconds}>{seconds ? `${seconds} seconds` : 'Off'}</option>
            ))}
          </select>
        </label>
        {room.turnSeconds > 0 && <p className="settings-note">When time runs out, the game calls a random uncalled number.</p>}
        {room.solo && <label className="field">
          <span>Bot difficulty</span>
          <select value={room.difficulty} disabled={busy} onChange={(event) => {
            onChange({ turnSeconds: room.turnSeconds, difficulty: event.currentTarget.value as Difficulty });
          }}>
            {difficulties.map((difficulty) => (
              <option key={difficulty} value={difficulty}>{difficulty[0]}{difficulty.slice(1).toLowerCase()}</option>
            ))}
          </select>
        </label>}
      </div> : <p className="settings-note">Turn timer {room.turnSeconds ? `${room.turnSeconds} seconds` : 'off'}</p>}
    </section>
  );
}

function TurnTimer({ deadline, seconds }: { deadline: number; seconds: TurnSeconds }) {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const interval = window.setInterval(() => setNow(Date.now()), 200);
    return () => window.clearInterval(interval);
  }, []);
  const remaining = Math.max(0, Math.min(seconds, Math.ceil((deadline - now) / 1000)));

  return (
    <div className={`turn-timer${remaining <= 5 ? ' turn-timer-low' : ''}`} role="timer" aria-label="Turn time remaining">
      <span aria-hidden="true">⏱️</span> <strong>{remaining}s</strong>
    </div>
  );
}

function CompletedLines({ board, marked }: { board: number[]; marked: Set<number> }) {
  const lines = [];
  const indices = [0, 1, 2, 3, 4];
  const isComplete = (cells: number[]) => cells.every((index) => marked.has(board[index]!));

  for (const index of indices) {
    const center = index + 0.5;
    if (isComplete(indices.map((column) => index * 5 + column))) {
      lines.push(<line key={`row-${index}`} x1="0.22" y1={center} x2="4.78" y2={center} vectorEffect="non-scaling-stroke" />);
    }
    if (isComplete(indices.map((row) => row * 5 + index))) {
      lines.push(<line key={`column-${index}`} x1={center} y1="0.22" x2={center} y2="4.78" vectorEffect="non-scaling-stroke" />);
    }
  }
  if (isComplete(indices.map((index) => index * 6))) {
    lines.push(<line key="diagonal" x1="0.28" y1="0.28" x2="4.72" y2="4.72" vectorEffect="non-scaling-stroke" />);
  }
  if (isComplete(indices.map((index) => index * 4 + 4))) {
    lines.push(<line key="opposite-diagonal" x1="4.72" y1="0.28" x2="0.28" y2="4.72" vectorEffect="non-scaling-stroke" />);
  }

  return (
    <svg className="completed-lines" viewBox="0 0 5 5" preserveAspectRatio="none" data-completed-lines={lines.length} aria-hidden="true">
      {lines}
    </svg>
  );
}

function Players({ players, room }: { players: Player[]; room: Room }) {
  return (
    <section className="side-panel players-panel" aria-labelledby="players-title">
      <div className="side-heading">
        <h2 id="players-title">Players</h2>
        <span>{players.length} in room</span>
      </div>
      <ul className="player-list">
        {players.map((player, index) => {
          const isYou = player.id === room.you.id;
          const isTurn = player.id === room.currentPlayerId;
          const won = room.winnerIds.includes(player.id);
          const status = won ? 'Winner'
            : room.status === 'LOBBY' ? (player.ready ? 'Ready' : 'Setting up')
            : `${player.completedLines} ${player.completedLines === 1 ? 'line' : 'lines'}`;
          return <li key={player.id} className={isTurn ? 'active-player' : ''}>
            <span className={`avatar avatar-${index % 4}`} aria-hidden="true">{Array.from(player.name)[0]?.toUpperCase()}</span>
            <span className="player-name">{player.name}{isYou && <small> (you)</small>}{player.id === room.hostId && !room.solo && <small className="host-label">Host</small>}</span>
            <span className={`player-status${room.status === 'LOBBY' && player.ready ? ' ready' : ''}`}>
              {isTurn ? (player.bot ? 'Thinking…' : 'Calling') : status}
            </span>
          </li>;
        })}
      </ul>
      {room.status === 'LOBBY' && players.length < 2 && <p className="panel-message">Invite at least one friend to start.</p>}
    </section>
  );
}
