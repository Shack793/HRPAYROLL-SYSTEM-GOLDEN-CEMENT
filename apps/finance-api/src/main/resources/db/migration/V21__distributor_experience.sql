-- Personal portal preferences follow the signed-in person across devices.
CREATE TABLE sales.portal_preferences (
    user_id text PRIMARY KEY,
    customer_id uuid NOT NULL REFERENCES customers.customers(id),
    preferences jsonb NOT NULL DEFAULT '{}'::jsonb,
    updated_at timestamptz NOT NULL DEFAULT now()
);
