-- Phase 2: reschedule bookkeeping for appointments (PLAN.md 6.3).
-- previous_status lets a declined reschedule proposal fall back to the state it interrupted (ACCEPTED stays booked;
-- a declined counter-offer to a PENDING request cancels it). cancel_reason records why a booking ended.
ALTER TABLE appointments ADD COLUMN previous_status varchar(20);
ALTER TABLE appointments ADD COLUMN cancel_reason varchar(1000);
ALTER TABLE appointments ADD COLUMN cancelled_by uuid REFERENCES users(id);
CREATE INDEX ix_appointments_pending_expiry ON appointments (reservation_expires_at) WHERE status = 'PENDING';
CREATE INDEX ix_participants_user ON appointment_participants (user_id);
