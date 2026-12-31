-- eMeet: staff video meetings. The calls themselves run on LiveKit; this keeps who was invited, who came,
-- and what was written in the meeting's chat.
CREATE SCHEMA IF NOT EXISTS meet;

CREATE TABLE meet.meetings (
    id               uuid PRIMARY KEY,
    -- What goes in the link: three short groups of letters, e.g. kqz-hmwp-tre.
    code             text NOT NULL UNIQUE CHECK (code ~ '^[a-z]{3}-[a-z]{4}-[a-z]{3}$'),
    title            text NOT NULL CHECK (length(title) BETWEEN 1 AND 120),
    agenda           text NOT NULL DEFAULT '' CHECK (length(agenda) <= 4000),
    host_id          text NOT NULL,
    host_name        text NOT NULL,
    starts_at        timestamptz NOT NULL,
    duration_minutes int NOT NULL CHECK (duration_minutes BETWEEN 5 AND 480),
    -- Started on the spot ("Start a meeting") rather than booked for later.
    instant          boolean NOT NULL DEFAULT false,
    -- Locked: only people on the invite list get in; anyone else on the staff with the link is turned away.
    locked           boolean NOT NULL DEFAULT false,
    status           text NOT NULL DEFAULT 'SCHEDULED' CHECK (status IN ('SCHEDULED', 'LIVE', 'ENDED', 'CANCELLED')),
    started_at       timestamptz,
    ended_at         timestamptz,
    -- The most people in the room at once.
    peak             int NOT NULL DEFAULT 0,
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX meetings_starts_at ON meet.meetings (starts_at);
CREATE INDEX meetings_host ON meet.meetings (host_id);

CREATE TABLE meet.attendees (
    meeting_id      uuid NOT NULL REFERENCES meet.meetings (id) ON DELETE CASCADE,
    user_id         text NOT NULL,
    name            text NOT NULL,
    detail          text NOT NULL DEFAULT '',
    role            text NOT NULL CHECK (role IN ('HOST', 'GUEST')),
    response        text NOT NULL DEFAULT 'PENDING' CHECK (response IN ('PENDING', 'ACCEPTED', 'DECLINED')),
    -- Null when they came in with the link rather than being invited.
    invited_by      text,
    invited_at      timestamptz NOT NULL DEFAULT now(),
    in_room         boolean NOT NULL DEFAULT false,
    first_joined_at timestamptz,
    last_left_at    timestamptz,
    PRIMARY KEY (meeting_id, user_id)
);
CREATE INDEX attendees_user ON meet.attendees (user_id);

CREATE TABLE meet.messages (
    id         bigserial PRIMARY KEY,
    meeting_id uuid NOT NULL REFERENCES meet.meetings (id) ON DELETE CASCADE,
    user_id    text NOT NULL,
    name       text NOT NULL,
    body       text NOT NULL CHECK (length(body) BETWEEN 1 AND 2000),
    -- The browser's own id for the message, so a retried send is saved once.
    client_id  uuid NOT NULL,
    sent_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (meeting_id, client_id)
);
CREATE INDEX messages_meeting ON meet.messages (meeting_id, id);
