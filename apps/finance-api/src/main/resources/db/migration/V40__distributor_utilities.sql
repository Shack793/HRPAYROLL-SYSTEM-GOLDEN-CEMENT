CREATE TABLE sales.distributor_expenses (
 id uuid PRIMARY KEY,
 customer_id uuid NOT NULL REFERENCES customers.customers(id),
 category text NOT NULL CHECK (category IN ('BILL','TRUCK_FUNDING','FUEL','MAINTENANCE','OTHER')),
 description text NOT NULL,
 amount numeric(19,2) NOT NULL CHECK (amount > 0),
 expense_date date NOT NULL,
 due_date date,
 reference text,
 vehicle_reg text,
 paid boolean NOT NULL DEFAULT false,
 created_by text NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON sales.distributor_expenses(customer_id, expense_date DESC);
