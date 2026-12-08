CREATE TABLE sales.prospects (
 id uuid PRIMARY KEY, owner_id text NOT NULL, name text NOT NULL, phone text,
 stage text NOT NULL CHECK(stage IN ('CONTACT','QUALIFIED','APPLICATION','FIRST_ORDER','REPEAT','LOST')),
 expected_tonnes numeric(14,3) NOT NULL DEFAULT 0 CHECK(expected_tonnes>=0),
 next_action text, due_on date, lost_reason text, customer_id uuid REFERENCES customers.customers(id),
 created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE sales.coaching (
 id uuid PRIMARY KEY, manager_id text NOT NULL, officer_id text NOT NULL,
 note text NOT NULL, next_action text NOT NULL, due_on date NOT NULL,
 done boolean NOT NULL DEFAULT false, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE sales.staff_preferences (user_id text PRIMARY KEY, preferences jsonb NOT NULL DEFAULT '{}'::jsonb);
CREATE TABLE sales.forecast_snapshots (
 id uuid PRIMARY KEY, owner_id text NOT NULL, month date NOT NULL,
 confirmed numeric(14,3) NOT NULL, likely numeric(14,3) NOT NULL, potential numeric(14,3) NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE sales.activities ADD COLUMN latitude numeric(10,7), ADD COLUMN longitude numeric(10,7);
CREATE TABLE sales.activity_attachments (
 id uuid PRIMARY KEY, activity_id uuid NOT NULL REFERENCES sales.activities(id),
 filename text NOT NULL, content_type text NOT NULL, bytes bytea NOT NULL,
 CHECK(octet_length(bytes)<=5242880)
);
CREATE INDEX ix_prospects_owner ON sales.prospects(owner_id,stage);
