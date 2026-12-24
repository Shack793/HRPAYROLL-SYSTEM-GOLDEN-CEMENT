UPDATE sales.orders o SET transport_source = 'COMPANY' WHERE o.collection = 'DELIVERY' AND EXISTS (SELECT 1 FROM sales.loading_slips l WHERE l.order_id = o.id AND l.company_truck);
