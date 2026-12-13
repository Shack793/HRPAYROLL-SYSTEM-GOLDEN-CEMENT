-- A distributor confirms with their authenticator code (or a passkey) before wallet money moves for an order: paying
-- it from the wallet, or sending an order that free wallet money pays. When and by whom that was confirmed shows on
-- the wallet ("Verified with 2FA") and in the order's history. Empty for orders sent before the check existed and for
-- orders Golden Cement staff take, who confirm their own second factor at sign-in.
ALTER TABLE sales.orders
    ADD COLUMN wallet_confirmed_at   timestamptz,
    ADD COLUMN wallet_confirmed_name text;
