-- Private distributor-to-retailer billing. No postings to Golden Cement's receivables or ledger.
CREATE TABLE sales.retailer_billing_settings (
 customer_id uuid PRIMARY KEY REFERENCES customers.customers(id),
 trading_name text, address text, phone text, email text, bank_name text, bank_account text, bank_holder text,
 momo_network text, momo_number text, momo_holder text, payment_note text,
 default_terms text NOT NULL DEFAULT 'PREPAID' CHECK (default_terms IN ('PREPAID','DEPOSIT','COLLECTION','CREDIT')),
 deposit_percent numeric(5,2) NOT NULL DEFAULT 30 CHECK (deposit_percent > 0 AND deposit_percent <= 100),
 credit_days integer NOT NULL DEFAULT 7 CHECK (credit_days BETWEEN 0 AND 90),
 destinations_confirmed_at timestamptz, updated_by text, updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE sales.retailer_accounts (
 id uuid PRIMARY KEY, customer_id uuid NOT NULL REFERENCES customers.customers(id), retailer_id text NOT NULL,
 account_no text NOT NULL UNIQUE, terms text CHECK (terms IN ('PREPAID','DEPOSIT','COLLECTION','CREDIT')),
 credit_limit numeric(19,2) NOT NULL DEFAULT 0 CHECK (credit_limit >= 0),
 created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(customer_id,retailer_id)
);
CREATE TABLE sales.retailer_invoices (
 id uuid PRIMARY KEY, customer_id uuid NOT NULL REFERENCES customers.customers(id), account_id uuid NOT NULL REFERENCES sales.retailer_accounts(id),
 order_id uuid NOT NULL UNIQUE REFERENCES sales.retailer_orders(id), invoice_no text NOT NULL UNIQUE,
 invoice_date date NOT NULL, due_date date NOT NULL, total numeric(19,2) NOT NULL CHECK(total > 0),
 terms text NOT NULL CHECK(terms IN ('PREPAID','DEPOSIT','COLLECTION','CREDIT')),
 deposit_percent numeric(5,2) NOT NULL, status text NOT NULL DEFAULT 'ISSUED' CHECK(status IN ('ISSUED','VOID')),
 seller jsonb NOT NULL, buyer jsonb NOT NULL, lines jsonb NOT NULL, verify_token text NOT NULL UNIQUE,
 created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE sales.retailer_payments (
 id uuid PRIMARY KEY, customer_id uuid NOT NULL REFERENCES customers.customers(id), account_id uuid NOT NULL REFERENCES sales.retailer_accounts(id),
 invoice_id uuid REFERENCES sales.retailer_invoices(id), payment_no text NOT NULL UNIQUE, receipt_no text UNIQUE,
 amount numeric(19,2) NOT NULL CHECK(amount > 0), method text NOT NULL CHECK(method IN ('BANK','MOMO','CASH')),
 reference text, paid_on date NOT NULL, note text,
 status text NOT NULL DEFAULT 'REPORTED' CHECK(status IN ('REPORTED','CONFIRMED','REJECTED','REVERSED')),
 request_key uuid NOT NULL, reported_by text NOT NULL, reported_name text NOT NULL, confirmed_by text, confirmed_name text,
 confirmed_at timestamptz, decision_note text, seller jsonb, buyer jsonb, receipt_snapshot jsonb,
 verify_token text NOT NULL UNIQUE, created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(customer_id,request_key)
);
CREATE UNIQUE INDEX ux_retailer_transfer_reference ON sales.retailer_payments(customer_id,method,lower(reference))
 WHERE method <> 'CASH' AND status IN ('REPORTED','CONFIRMED');
CREATE TABLE sales.retailer_allocations (
 seq bigserial PRIMARY KEY, payment_id uuid NOT NULL REFERENCES sales.retailer_payments(id),
 invoice_id uuid NOT NULL REFERENCES sales.retailer_invoices(id), amount numeric(19,2) NOT NULL CHECK(amount <> 0),
 created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE sales.retailer_billing_requests (
 id uuid PRIMARY KEY, customer_id uuid NOT NULL REFERENCES customers.customers(id), account_id uuid NOT NULL REFERENCES sales.retailer_accounts(id),
 kind text NOT NULL CHECK(kind IN ('CREDIT_NOTE','REFUND','REVERSAL')), invoice_id uuid REFERENCES sales.retailer_invoices(id),
 payment_id uuid REFERENCES sales.retailer_payments(id), amount numeric(19,2) NOT NULL CHECK(amount > 0), reason text NOT NULL,
 status text NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','APPROVED','REJECTED','SETTLED')),
 requested_by text NOT NULL, requested_name text NOT NULL, decided_by text, decided_name text, decided_at timestamptz,
 decision_note text, document_no text UNIQUE, seller jsonb, buyer jsonb, verify_token text NOT NULL UNIQUE,
 settled_at timestamptz, settled_by text, settlement_method text, settlement_reference text,
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE sales.retailer_payment_files (
 id uuid PRIMARY KEY, payment_id uuid NOT NULL REFERENCES sales.retailer_payments(id), filename text NOT NULL,
 content_type text NOT NULL, content bytea NOT NULL CHECK(octet_length(content) <= 5242880), created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_retailer_invoice_account ON sales.retailer_invoices(account_id,invoice_date);
CREATE INDEX ix_retailer_payment_account ON sales.retailer_payments(account_id,created_at);
CREATE INDEX ix_retailer_request_customer ON sales.retailer_billing_requests(customer_id,status);
CREATE INDEX ix_retailer_allocation_invoice ON sales.retailer_allocations(invoice_id);
-- Application roles may append allocations, never edit their history.
