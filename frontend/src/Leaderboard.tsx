import { useEffect, useState } from 'react';
import { api } from './game';
import type { LeaderboardEntry } from './game';
import { Dialog } from './Dialog';

type BoardState =
  | { status: 'loading' }
  | { status: 'ready'; entries: LeaderboardEntry[] }
  | { status: 'failed'; message: string };

export function Leaderboard({ onClose }: { onClose: () => void }) {
  const [state, setState] = useState<BoardState>({ status: 'loading' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const abort = new AbortController();
    let loading = false;
    async function refresh() {
      if (loading) return;
      loading = true;
      try {
        const entries = await api.leaderboard(abort.signal);
        if (!abort.signal.aborted) setState({ status: 'ready', entries });
      } catch (error) {
        if (!abort.signal.aborted) setState({
          status: 'failed',
          message: error instanceof Error ? error.message : 'Could not load the leaderboard.',
        });
      } finally {
        loading = false;
      }
    }
    void refresh();
    const interval = window.setInterval(() => void refresh(), 5000);
    return () => {
      abort.abort();
      window.clearInterval(interval);
    };
  }, [attempt]);

  return (
    <Dialog title="All-time leaderboard" icon="🏅" onClose={onClose}>
      <p>Each human player who wins with five lines earns one point.</p>
      {state.status === 'loading' && <p role="status">Loading scores…</p>}
      {state.status === 'failed' && <>
        <p className="error-message" role="alert">{state.message}</p>
        <div className="dialog-actions">
          <button className="button button-secondary" type="button" onClick={() => {
            setState({ status: 'loading' });
            setAttempt((current) => current + 1);
          }}>Try again</button>
        </div>
      </>}
      {state.status === 'ready' && (state.entries.length === 0 ? (
        <p>No scores yet. Win a round to get on the board!</p>
      ) : (
        <table className="leaderboard-table" aria-label="All-time points">
          <thead><tr><th scope="col">Rank</th><th scope="col">Player</th><th scope="col">Points</th></tr></thead>
          <tbody>
            {state.entries.map((entry, index) => (
              <tr key={index}>
                <td>{index + 1}</td>
                <th scope="row">{entry.name}</th>
                <td>{entry.points.toLocaleString()}</td>
              </tr>
            ))}
          </tbody>
        </table>
      ))}
    </Dialog>
  );
}
