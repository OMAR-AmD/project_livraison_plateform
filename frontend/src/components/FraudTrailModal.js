'use client';

import { useEffect, useState } from 'react';
import Modal from '@/components/Modal';
import { adminSaveTrajectoryReview } from '@/lib/api';

const W = 600;
const H = 140;

/**
 * The per-fix score curve for one delivery.
 *
 * Everything drawn here comes from the run that actually happened: one point
 * per position broadcast, the threshold that decided each point, and the peak.
 * There is no smoothing and no aggregation, because the shape of the curve is
 * the evidence — a model that averaged its output into a single verdict would
 * hide the difference between a one-off spike and a sustained pattern, which
 * is the difference a supervisor has to act on.
 */
function ScoreCurve({ points }) {
  if (!points || points.length === 0) return null;

  // x spans the elapsed time, not the index, so a gap between two fixes shows
  // up as a gap. A courier whose phone slept for three minutes should not look
  // like one who moved smoothly through it.
  const t0 = points[0].at;
  const span = Math.max(1, points[points.length - 1].at - t0);
  const x = (p) => ((p.at - t0) / span) * W;
  const y = (score) => H - score * H;

  const line = points.map((p) => `${x(p).toFixed(1)},${y(p.score).toFixed(1)}`).join(' ');

  // The threshold can in principle differ between fixes if the model was
  // redeployed mid-run, so it is read off the newest point and the caveat is
  // surfaced rather than assumed away.
  const threshold = points[points.length - 1].threshold;

  return (
    <div>
      <svg
        viewBox={`0 0 ${W} ${H}`}
        preserveAspectRatio="none"
        className="h-32 w-full"
        role="img"
        aria-label={`Trajectory anomaly score over ${points.length} position updates, threshold ${Math.round(threshold * 100)} percent, peak ${Math.round(Math.max(...points.map((p) => p.score)) * 100)} percent`}
      >
        {/* Threshold. Drawn under the data so it never hides a spike. */}
        <line
          x1="0"
          x2={W}
          y1={y(threshold)}
          y2={y(threshold)}
          stroke="currentColor"
          strokeWidth="1"
          strokeDasharray="5 4"
          className="text-warn-400/70"
          vectorEffect="non-scaling-stroke"
        />
        <polyline
          points={line}
          fill="none"
          stroke="currentColor"
          strokeWidth="1.75"
          strokeLinejoin="round"
          strokeLinecap="round"
          className="text-info-400"
          vectorEffect="non-scaling-stroke"
        />
        {/* Vertical ticks rather than dots: a dot would be stretched into an
            ellipse by the non-uniform scaling that lets the curve fill its
            container at any width. */}
        {points.filter((p) => p.fraud).map((p) => (
          <line
            key={p.at}
            x1={x(p)}
            x2={x(p)}
            y1={y(p.score) - 6}
            y2={y(p.score) + 6}
            stroke="currentColor"
            strokeWidth="2.5"
            className="text-danger-400"
            vectorEffect="non-scaling-stroke"
          />
        ))}
      </svg>
      <div className="mt-1 flex justify-between text-[0.7rem] text-content-faint tabular">
        <span>0%</span>
        <span className="text-warn-400/90">
          threshold {Math.round(threshold * 100)}%
        </span>
        <span>100%</span>
      </div>
    </div>
  );
}

function Stat({ label, value }) {
  return (
    <div className="rounded-md border border-line bg-surface-raised px-3 py-2">
      <p className="text-[0.7rem] uppercase tracking-wide text-content-faint">{label}</p>
      <p className="mt-0.5 font-semibold text-content tabular">{value}</p>
    </div>
  );
}

/**
 * Opens the trajectory behind a risk tag.
 *
 * @param {object|null} trail     summary from /fraud-trails, used for the title
 * @param {object|null} fullTrail the per-fix series from /{id}/fraud-trail
 */
export default function FraudTrailModal({ isOpen, onClose, delivery, trail, fullTrail, loading, error, review, onReviewSaved, integrity, integrityLoading, integrityError }) {
  const [decision, setDecision] = useState('');
  const [note, setNote] = useState('');
  const [saving, setSaving] = useState(false);
  const [reviewError, setReviewError] = useState(null);

  // Re-sync the form whenever a different delivery or a newer saved review
  // arrives, so reopening the modal never shows a stale decision.
  useEffect(() => {
    setDecision(review?.decision ?? '');
    setNote(review?.note ?? '');
    setReviewError(null);
  }, [review?.deliveryId, review?.decision, review?.note, review?.reviewedAt, delivery?.id]);

  if (!isOpen) return null;

  const points = fullTrail?.points ?? [];
  const peak = trail ? Math.round(trail.peakScore * 100) : null;

  const handleSaveReview = async () => {
    if (!decision || !delivery?.id || saving) return;
    setSaving(true);
    setReviewError(null);
    try {
      const saved = await adminSaveTrajectoryReview(delivery.id, decision, note.trim() || null);
      onReviewSaved?.(saved);
    } catch (err) {
      setReviewError(err.message || 'the review could not be saved');
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal isOpen={isOpen} onClose={onClose} title="Trajectory risk">
      <div className="space-y-5">
        {delivery && (
          <div>
            <p className="font-semibold text-content">{delivery.description}</p>
            <p className="mt-0.5 font-mono text-xs text-content-faint">
              {delivery.id.slice(0, 8)}
              {delivery.courierEmail ? ` · ${delivery.courierEmail}` : ' · unassigned'}
            </p>
          </div>
        )}

        {loading && <p className="text-sm text-content-muted">Loading the score trail…</p>}

        {!loading && error && (
          <p className="rounded-md border border-danger-500/25 bg-danger-500/10 px-3 py-2 text-sm text-danger-300">
            The score trail could not be read: {error}
          </p>
        )}

        {!loading && !error && (
          <>
            {points.length === 0 ? (
              <p className="text-sm text-content-muted">
                No position updates were scored for this delivery. The model sees
                one point per broadcast, so a delivery that was never driven has
                no curve to draw.
              </p>
            ) : (
              <>
                <ScoreCurve points={points} />

                <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                  <Stat
                    label="Peak risk"
                    value={peak != null ? `${peak}%` : '—'}
                  />
                  <Stat
                    label="Fixes scored"
                    value={points.length}
                  />
                  <Stat
                    label="Above threshold"
                    value={
                      trail
                        ? `${trail.flaggedFixes} (${trail.flaggedPercent}%)`
                        : '—'
                    }
                  />
                  <Stat
                    label="Top speed"
                    value={`${Math.max(...points.map((p) => p.speedMps ?? 0)).toFixed(1)} m/s`}
                  />
                </div>

                {trail?.flagged && (
                  <p className="rounded-md border border-danger-500/25 bg-danger-500/10 px-3 py-2 text-sm text-danger-300">
                    The model rated {trail.flaggedFixes} of {trail.totalFixes}{' '}
                    position updates above its {Math.round((fullTrail?.threshold ?? 0) * 100)}%
                    threshold. The run is flagged because three updates in a row
                    were above it, or a single update scored 97% or more.
                    Automatic alerts go to administrators only; the client is
                    not notified before a human decision.
                  </p>
                )}

                <p className="text-xs leading-relaxed text-content-faint">
                  The score is what a random forest trained offline on a
                  simulated city returns for this single position update, as
                  evaluated live by the service on every broadcast. It is a
                  reason to look, not proof of wrongdoing: a courier circling
                  a block for lighting looks a lot like a courier stalling, and
                  the model is deliberately reluctant to treat the first one as
                  suspicious. Training data is synthetic — no real courier has driven
                  this platform long enough to have produced history.
                </p>
              </>
            )}

            {(integrity || integrityLoading || integrityError) && (
              <div className="rounded-md border border-line bg-surface-raised p-3.5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h3 className="text-sm font-semibold text-content">Independent signals</h3>
                  {integrity && (
                    <span
                      className={`text-xs ${
                        integrity.raisedCount > 0 ? 'text-danger-300' : 'text-content-faint'
                      }`}
                    >
                      {integrity.raisedCount > 0
                        ? `${integrity.raisedCount} raised · ${integrity.availableCount} checked`
                        : `Nothing raised · ${integrity.availableCount} checked`}
                    </span>
                  )}
                </div>
                <p className="mt-1 text-xs leading-relaxed text-content-faint">
                  Rule-based facts from proof of delivery, handover code, customer rating and
                  prior admin reviews. They corroborate or contradict the trajectory anomaly;
                  they are not a new model score.
                </p>

                {integrityLoading && (
                  <p className="mt-3 text-sm text-content-muted">Checking independent signals…</p>
                )}
                {integrityError && (
                  <p role="alert" className="mt-3 text-xs text-danger-300">
                    Signals could not be read: {integrityError}
                  </p>
                )}
                {integrity && (
                  <ul className="mt-3 space-y-2">
                    {integrity.signals.map((signal) => {
                      const tone =
                        signal.state === 'RAISED'
                          ? 'bg-danger-500/15 text-danger-300'
                          : signal.state === 'CLEAR'
                            ? 'bg-info-400/15 text-info-400'
                            : signal.state === 'NEUTRAL'
                              ? 'border border-line text-content-muted'
                              : 'border border-line text-content-faint';
                      return (
                        <li key={signal.code} className="rounded border border-line/60 px-2.5 py-2">
                          <div className="flex flex-wrap items-center justify-between gap-2">
                            <span className="text-xs font-medium text-content">{signal.label}</span>
                            <span
                              className={`rounded-full px-2 py-0.5 text-[0.62rem] font-semibold uppercase tracking-wide ${tone}`}
                            >
                              {signal.state.toLowerCase()}
                            </span>
                          </div>
                          <p className="mt-1 text-xs leading-relaxed text-content-faint">
                            {signal.detail}
                          </p>
                        </li>
                      );
                    })}
                  </ul>
                )}
              </div>
            )}

            {trail && (
              <div className="rounded-md border border-line bg-surface-raised p-3.5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h3 className="text-sm font-semibold text-content">Admin review</h3>
                  {review ? (
                    <span className="text-xs text-content-faint">
                      Last saved {new Date(review.reviewedAt).toLocaleString()}
                    </span>
                  ) : (
                    <span className="text-xs text-content-faint">No decision saved yet</span>
                  )}
                </div>
                <p className="mt-1 text-xs leading-relaxed text-content-faint">
                  Your decision is stored as a label for the trajectory model.{' '}
                  <span className="text-content-muted">Confirm</span> means the anomaly is real;{' '}
                  <span className="text-content-muted">Dismiss</span> means it is a false alarm;{' '}
                  <span className="text-content-muted">Escalate</span> means it needs investigation.
                </p>

                <div className="mt-3 flex flex-wrap gap-2" role="group" aria-label="Review decision">
                  {[
                    ['CONFIRMED', 'Confirm anomaly'],
                    ['DISMISSED', 'Dismiss false alarm'],
                    ['ESCALATED', 'Escalate'],
                  ].map(([value, label]) => (
                    <button
                      key={value}
                      type="button"
                      aria-pressed={decision === value}
                      onClick={() => setDecision(value)}
                      className={decision === value ? 'btn-primary btn-sm' : 'btn-secondary btn-sm'}
                    >
                      {label}
                    </button>
                  ))}
                </div>

                <label htmlFor="trajectory-review-note" className="label mt-3 block">
                  Note (optional)
                </label>
                <textarea
                  id="trajectory-review-note"
                  rows={2}
                  maxLength={500}
                  value={note}
                  onChange={(e) => setNote(e.target.value)}
                  placeholder="Why? e.g. courier called, GPS tunnel, repeated pattern."
                  className="input mt-1 w-full"
                />
                {review?.note && (
                  <p className="mt-1 text-xs text-content-faint">Saved note: {review.note}</p>
                )}
                {reviewError && (
                  <p role="alert" className="mt-2 text-xs text-danger-300">
                    Could not save the review: {reviewError}
                  </p>
                )}

                <div className="mt-3 flex items-center justify-end gap-3">
                  {review && (
                    <span className="text-xs text-content-faint">Current: {review.decision}</span>
                  )}
                  <button
                    type="button"
                    onClick={handleSaveReview}
                    disabled={!decision || saving}
                    className="btn-primary btn-sm disabled:opacity-50"
                  >
                    {saving ? 'Saving…' : review ? 'Update review' : 'Save review'}
                  </button>
                </div>
              </div>
            )}
          </>
        )}
      </div>
    </Modal>
  );
}