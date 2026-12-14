import { useCallback } from 'react';
import type { ReactNode } from 'react';

export function Dialog({ title, onClose, children, dismissible = true, icon }: {
  title: string;
  onClose: () => void;
  children: ReactNode;
  dismissible?: boolean;
  icon?: string;
}) {
  const activate = useCallback((dialog: HTMLDialogElement | null) => {
    if (dialog && !dialog.open) dialog.showModal();
  }, []);

  return (
    <dialog ref={activate} aria-label={title} className="dialog" onClose={onClose} onCancel={(event) => {
      if (!dismissible) event.preventDefault();
    }} onClick={(event) => {
      if (dismissible && event.target === event.currentTarget) event.currentTarget.close();
    }}>
      <div className="dialog-content">
        <div className="dialog-heading">
          <h2>{icon && <span className="dialog-icon" aria-hidden="true">{icon}</span>}{title}</h2>
          <button className="button dialog-close" type="button" disabled={!dismissible} onClick={(event) => {
            event.currentTarget.closest('dialog')?.close();
          }} aria-label="Close dialog">×</button>
        </div>
        {children}
      </div>
    </dialog>
  );
}
