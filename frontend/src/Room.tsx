import { useCallback, useEffect, useRef, useState } from 'react';
import { Client } from '@stomp/stompjs';
import { ApiError, api, LETTERS, NUMBERS, readDraft, saveDraft, shuffledBoard } from './game';
import type { Player, Room, Session } from './game';

interface RoomViewProps {
  session: Session;
  initialRoom?: Room;
  onInvite: () => void;
  onHome: (mode: 'keep' | 'forget' | 'expired') => void;
}

type Connection = 'connecting' | 'online' | 'reconnecting';

export function RoomView({ session, initialRoom, onInvite, onHome }: RoomViewProps) {
  const [room, setRoom] = useState(initialRoom);
  const [draft, setDraft] = useState(() => initialRoom?.you.board.length
    ? initialRoom.you.board
    : readDraft(session));
  const [selected, setSelected] = useState(() => Math.max(0, draft.indexOf(0)));
  const [connection, setConnection] = useState<Connection>('connecting');
  const [loadError, setLoadError] = useState('');
  const [actionError, setActionError] = useState('');
  const [busy, setBusy] = useState(false);
  const [retry, setRetry] = useState(0);
  const home = useRef(onHome);

  useEffect(() => {
    home.current = onHome;
  }, [onHome]);

  const accept = useCallback((snapshot: Room) => {
    setRoom((previous) => !previous || snapshot.revision > previous.revision ? snapshot : previous);
    setLoadError('');
  }, []);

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
          home.current('expired');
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
  }, [accept, retry, session]);

  function updateDraft(board: number[]) {
    setDraft(board);
    saveDraft(session, board);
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
        onHome('expired');
      } else {
        setActionError(error instanceof Error ? error.message : 'Could not complete that action.');
      }
    } finally {
      setBusy(false);
    }
  }

  async function leave() {
    if (!room || room.status === 'PLAYING') {
      onHome('keep');
      return;
    }
    if (room.status === 'FINISHED') {
      onHome('forget');
      return;
    }
    if (busy) return;
    setBusy(true);
    setActionError('');
    try {
      await api.leave(session);
      onHome('forget');
    } catch (error) {
      if (error instanceof ApiError && [401, 403, 404].includes(error.status)) {
        onHome('expired');
      } else {
        setActionError(error instanceof Error ? error.message : 'Could not leave the room.');
      }
    } finally {
      setBusy(false);
    }
  }

  if (!room) {
    return (
      <main className="shell room loading-room">
        <h1>Room {session.code}</h1>
        <p role="status">{loadError || 'Restoring your seat…'}</p>
        {loadError && <button className="button button-primary" onClick={() => {
          setLoadError('');
          setRetry((attempt) => attempt + 1);
        }}>Retry connection</button>}
        <button className="button button-quiet" onClick={() => void leave()}>Back to home</button>
      </main>
    );
  }

  const you = room.players.find((player) => player.id === room.you.id);
  if (!you) return null;

  const isLobby = room.status === 'LOBBY';
  const isPlaying = room.status === 'PLAYING';
  const isFinished = room.status === 'FINISHED';
  const editing = isLobby && !you.ready;
  const yourTurn = isPlaying && room.currentPlayerId === you.id;
  const turnPlayer = room.players.find((player) => player.id === room.currentPlayerId);
  const marked = new Set(room.calledNumbers);
  const lastCall = room.calledNumbers.at(-1);
  const filledCount = draft.filter(Boolean).length;
  const displayBoard = editing ? draft : room.you.board;
  const winners = room.players.filter((player) => room.winnerIds.includes(player.id));
  const yourWin = room.winnerIds.includes(you.id);
  const winnerNames = new Intl.ListFormat('en').format(winners.map((winner) => winner.name));
  const title = isLobby ? (you.ready ? 'Board ready' : 'Set up your board')
    : isPlaying ? (yourTurn ? 'Your turn' : `${turnPlayer?.name ?? 'A player'}’s turn`)
    : winners.length > 1 ? 'Shared BINGO!'
    : yourWin ? 'You got BINGO!' : 'BINGO!';
  const instructions = isLobby
    ? (you.ready ? 'Waiting for everyone to be ready.' : 'Choose a square, then a number, or shuffle your board.')
    : isPlaying
      ? (yourTurn ? 'Pick any uncalled number from your board.' : 'Called numbers are crossed off automatically.')
      : winners.length > 1 ? `${winnerNames} share the win.`
      : yourWin ? 'You completed five lines.' : `${winnerNames} reached five lines first.`;

  return (
    <main className="room shell">
      <div className="room-topline">
        <p className="room-id">Room <button type="button" className="room-code" onClick={onInvite} aria-label={`Show invite link for room ${room.code}`}>{room.code}</button></p>
        <span className={`connection connection-${connection}`} role="status">
          {connection === 'online' ? 'Live' : connection === 'connecting' ? 'Connecting' : 'Reconnecting'}
        </span>
      </div>
      <div className="room-layout">
        <section className={isFinished ? 'game-panel game-finished' : 'game-panel'} aria-labelledby="game-title">
          <div className="game-heading" aria-live="polite">
            <div>
              <h1 id="game-title">{title}</h1>
              <p>{instructions}</p>
            </div>
            {!isLobby && lastCall && <div className="last-call"><span>Last call</span><strong>{lastCall}</strong></div>}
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
            </div>
            <div className="board-caption">
              {isLobby ? (editing ? `${filledCount} of 25 squares filled` : 'Your arrangement is private')
                : `${you.completedLines} ${you.completedLines === 1 ? 'line' : 'lines'} completed`}
            </div>
          </div>
          {actionError && <p className="error-message action-error" role="alert">{actionError}</p>}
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
      {!isPlaying && <div className="room-bottom">
        <button className="button button-quiet" type="button" disabled={busy} onClick={() => void leave()}>
          <span aria-hidden="true">←</span> {isLobby ? 'Leave room' : 'Back to home'}
        </button>
      </div>}
    </main>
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
            <span className="player-name">{player.name}{isYou && <small> (you)</small>}</span>
            <span className={`player-status${room.status === 'LOBBY' && player.ready ? ' ready' : ''}`}>{isTurn ? 'Calling' : status}</span>
          </li>;
        })}
      </ul>
      {room.status === 'LOBBY' && players.length < 2 && <p className="panel-message">Invite at least one friend to start.</p>}
    </section>
  );
}
