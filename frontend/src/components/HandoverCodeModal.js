'use client';

import { useEffect, useState } from 'react';
import { QRCodeSVG } from 'qrcode.react';
import Modal from './Modal';
import { clientGetHandoverCode } from '@/lib/api';

/**
 * The recipient's side of the handover: shows the rotating six-digit code as a
 * QR and as big digits the courier can type.
 *
 * The code is HMAC-derived server-side per order and per 30-second time step
 * (TOTP-style), issued only to the owning client, and refused once the order
 * closes. A screenshot or forwarded photo goes stale within half a minute; the
 * courier's server-side check accepts the current step plus one step of clock
 * skew. The sealed proof records that a handover code was used.
 */
export default function HandoverCodeModal({ deliveryId, description, onClose }) {
  const [code, setCode] = useState(null);
  const [expiresAt, setExpiresAt] = useState(null);
  const [periodSeconds, setPeriodSeconds] = useState(30);
  const [now, setNow] = useState(() => Math.floor(Date.now() / 1000));
  const [error, setError] = useState(null);

  // Load the current code once, then tick every second.
  useEffect(() => {
    let cancelled = false;
    clientGetHandoverCode(deliveryId)
      .then((data) => {
        if (cancelled) return;
        setCode(data.code);
        setExpiresAt(data.expiresAt ?? null);
        setPeriodSeconds(data.periodSeconds ?? 30);
        setError(null);
      })
      .catch((e) => {
        if (!cancelled) setError(e.message || 'Could not load the handover code.');
      });
    const tick = setInterval(() => setNow(Math.floor(Date.now() / 1000)), 1000);
    return () => {
      cancelled = true;
      clearInterval(tick);
    };
  }, [deliveryId]);

  // Fetch the next code when the current step expires.
  useEffect(() => {
    if (!expiresAt || now < expiresAt) return undefined;
    let cancelled = false;
    clientGetHandoverCode(deliveryId)
      .then((data) => {
        if (cancelled) return;
        setCode(data.code);
        setExpiresAt(data.expiresAt ?? null);
        setPeriodSeconds(data.periodSeconds ?? 30);
        setError(null);
      })
      .catch((e) => {
        if (!cancelled) setError(e.message || 'Could not refresh the handover code.');
      });
    return () => {
      cancelled = true;
    };
  }, [now, expiresAt, deliveryId]);

  const remaining = expiresAt ? Math.max(0, expiresAt - now) : null;
  const payload = code ? JSON.stringify({ v: 1, id: deliveryId, code }) : '';

  return (
    <Modal isOpen onClose={onClose} title="Handover code" description={description}>
      {error && <p className="text-sm text-danger-400">{error}</p>}
      {!error && !code && <p className="text-sm text-content-muted">Loading the code…</p>}
      {code && (
        <div className="flex flex-col items-center gap-4">
          <div className="rounded-xl bg-white p-4">
            <QRCodeSVG value={payload} size={200} level="M" />
          </div>
          <p className="font-mono text-4xl font-bold tracking-[0.3em] text-content" aria-label={`Handover code ${code}`}>
            {code}
          </p>
          <p className="text-xs text-content-muted" aria-live="polite">
            Code rotates in <span className="font-semibold text-content">{remaining ?? periodSeconds}s</span> — a screenshot expires.
          </p>
          <p className="text-center text-xs text-content-faint">
            Show this to your courier at the door. It refreshes every {periodSeconds} seconds and stops
            working once the order is delivered.
          </p>
        </div>
      )}
    </Modal>
  );
}
