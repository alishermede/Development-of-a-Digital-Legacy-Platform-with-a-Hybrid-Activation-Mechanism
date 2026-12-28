-- DIP-41: invitations that expired without an answer lose their name and phone (FR-INV-08). The hourly job looks for
-- them by this index; erased rows leave it.
create index person_unanswered_idx on person (invitation_expires_at) where invitation = 'SENT' and phone is not null;
