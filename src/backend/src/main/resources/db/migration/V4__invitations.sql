-- Invitations through the bot and the Mini App (DIP-41), derived from the contract v0.6.0: OwnerName,
-- InvitationAccept and MiniMe. Conventions as in V1.

-- The owner's name, which invited persons see in the bot and the Mini App (FR-INV-04). Null until the owner sets it
-- with PATCH /account; an owner without a name cannot send invitations. The server checks the characters (letters,
-- spaces, dots, hyphens, apostrophes); the database checks the length.
alter table owner add column name text check (char_length(name) between 1 and 60);

-- The language of the person's Mini App, for the bot's messages to them.
alter table contact add column language text check (language in ('kk', 'ru'));
