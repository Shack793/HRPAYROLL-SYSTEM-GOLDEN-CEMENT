-- Complaints distributors and retailers send without their name. Nothing here says who sent one: no person, no
-- account, and only the day it came in, because an exact time could be matched to a sign-in.
CREATE TABLE sales.complaints (
  id            uuid        PRIMARY KEY,
  reference     text        NOT NULL UNIQUE,
  topic         text        NOT NULL CHECK (topic IN ('SERVICE', 'DELIVERY', 'STAFF', 'QUALITY', 'BILLING', 'OTHER')),
  message       text        NOT NULL CHECK (length(message) BETWEEN 10 AND 2000),
  received_on   date        NOT NULL,
  status        text        NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW', 'READ', 'CLOSED')),
  reply         text        CHECK (reply IS NULL OR length(reply) <= 2000),
  handled_name  text,
  handled_at    timestamptz
);
CREATE INDEX ix_complaints_status ON sales.complaints (status, received_on DESC);
