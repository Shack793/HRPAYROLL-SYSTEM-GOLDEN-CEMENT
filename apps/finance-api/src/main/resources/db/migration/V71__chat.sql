-- Messages: live chat between the people who move a truck or an order along. A conversation is between exactly two
-- parties: a desk (Sales, Accounts, Weighbridge, Gate, Loading bay, Appointments: everyone holding its roles), a
-- distributor (the account's own team), or one person (a retailer, or one member of staff writing to another). It may
-- be about one loading slip or one order. The same two parties and topic always share one conversation, which a new
-- message reopens once it was marked resolved.
CREATE SCHEMA IF NOT EXISTS chat;

CREATE TABLE chat.conversations (
    id              uuid PRIMARY KEY,
    -- DESK (a distributor or a desk to a desk), RETAILER (a retailer and their distributor), DIRECT (staff to staff)
    kind            text        NOT NULL CHECK (kind IN ('DESK', 'RETAILER', 'DIRECT')),
    -- The two parties and the topic, in a fixed order: one conversation per pair and topic.
    pair_key        text        NOT NULL UNIQUE,
    topic_type      text        CHECK (topic_type IN ('SLIP', 'ORDER')),
    topic_id        uuid,
    topic_ref       text,
    topic_detail    text,
    status          text        NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED')),
    resolved_by     text,
    resolved_name   text,
    resolved_at     timestamptz,
    created_by      text        NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    last_message_id bigint,
    last_message_at timestamptz,
    CHECK ((topic_type IS NULL) = (topic_id IS NULL))
);
CREATE INDEX ix_chat_conversations_recent ON chat.conversations (last_message_at DESC NULLS LAST);
CREATE INDEX ix_chat_conversations_topic ON chat.conversations (topic_type, topic_id);

-- Side A and side B. For a desk, who took the conversation (one person answers; the rest of the desk still sees it).
CREATE TABLE chat.parties (
    conversation_id uuid        NOT NULL REFERENCES chat.conversations (id) ON DELETE CASCADE,
    side            char(1)     NOT NULL CHECK (side IN ('A', 'B')),
    party_type      text        NOT NULL CHECK (party_type IN ('DESK', 'CUSTOMER', 'USER')),
    party_key       text        NOT NULL,
    label           text        NOT NULL,
    assignee_id     text,
    assignee_name   text,
    assigned_at     timestamptz,
    -- The newest message a text reminder went out for (distributors only), so each wait is nudged once.
    nudged_through  bigint,
    PRIMARY KEY (conversation_id, side)
);
CREATE INDEX ix_chat_parties_party ON chat.parties (party_type, party_key);

CREATE TABLE chat.attachments (
    id              uuid PRIMARY KEY,
    uploaded_by     text        NOT NULL,
    conversation_id uuid        REFERENCES chat.conversations (id) ON DELETE CASCADE,
    file_name       text        NOT NULL,
    content_type    text        NOT NULL CHECK (content_type IN ('image/jpeg', 'image/png', 'application/pdf')),
    size_bytes      integer     NOT NULL CHECK (size_bytes > 0 AND size_bytes <= 5242880),
    data            bytea       NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_chat_attachments_unattached ON chat.attachments (created_at) WHERE conversation_id IS NULL;

CREATE TABLE chat.messages (
    id              bigserial PRIMARY KEY,
    conversation_id uuid        NOT NULL REFERENCES chat.conversations (id) ON DELETE CASCADE,
    -- The sender's own id for this message: sending twice (a retry, a double tap) stores it once.
    client_id       uuid,
    side            char(1)     CHECK (side IN ('A', 'B')),
    sender_id       text        NOT NULL,
    sender_name     text        NOT NULL,
    kind            text        NOT NULL DEFAULT 'TEXT' CHECK (kind IN ('TEXT', 'SYSTEM')),
    body            text        NOT NULL CHECK (char_length(body) <= 4000),
    attachment_id   uuid        REFERENCES chat.attachments (id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    CHECK (kind = 'SYSTEM' OR side IS NOT NULL)
);
CREATE INDEX ix_chat_messages_conversation ON chat.messages (conversation_id, id DESC);
CREATE UNIQUE INDEX ux_chat_messages_client ON chat.messages (conversation_id, sender_id, client_id) WHERE client_id IS NOT NULL;

-- How far each person has read, and for which side: "Seen" is the other side having read up to a message.
CREATE TABLE chat.reads (
    conversation_id uuid        NOT NULL REFERENCES chat.conversations (id) ON DELETE CASCADE,
    user_id         text        NOT NULL,
    side            char(1)     NOT NULL CHECK (side IN ('A', 'B')),
    last_read_id    bigint      NOT NULL,
    read_at         timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (conversation_id, user_id)
);
CREATE INDEX ix_chat_reads_user ON chat.reads (user_id);
