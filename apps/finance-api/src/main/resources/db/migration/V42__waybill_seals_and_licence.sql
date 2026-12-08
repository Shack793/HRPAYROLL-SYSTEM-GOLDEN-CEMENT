-- What the printed waybill carries beyond the weights: the seals on a bulk load and the driver's licence.
-- Entered when the waybill is first printed; a printed waybill never changes.
ALTER TABLE weighbridge.tickets
  ADD COLUMN seal_nos text CHECK (char_length(seal_nos) <= 200),
  ADD COLUMN driver_licence text CHECK (char_length(driver_licence) <= 40);
