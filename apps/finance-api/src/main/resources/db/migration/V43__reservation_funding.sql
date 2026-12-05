-- A reservation holds either credit (the account's limit) or deposits (money the customer has paid in).
-- They were one pool, so an on-credit order's reservation was subtracted from cash paid for another order:
-- a fully paid order stayed "waiting for payment" after the cashier confirmed the money.
ALTER TABLE creditcontrol.reservations
  ADD COLUMN funding text NOT NULL DEFAULT 'CREDIT' CHECK (funding IN ('CREDIT', 'DEPOSIT'));

-- Prepaid and cash accounts only ever spend deposits.
UPDATE creditcontrol.reservations r SET funding = 'DEPOSIT'
FROM customers.customers c
WHERE c.id = r.customer_id AND c.account_type IN ('PREPAID', 'CASH');

-- On a credit account, an order paid upfront (bank, mobile money, wallet) holds deposits too.
UPDATE creditcontrol.reservations r SET funding = 'DEPOSIT'
FROM sales.orders o
WHERE o.order_no = r.order_ref AND o.customer_id = r.customer_id AND o.payment_method <> 'CREDIT';

-- Every new reservation says which it is.
ALTER TABLE creditcontrol.reservations ALTER COLUMN funding DROP DEFAULT;
