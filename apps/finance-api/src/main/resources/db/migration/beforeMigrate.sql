-- Runs before every Flyway migrate. V41 gives appointment passes random tokens with pgcrypto's gen_random_bytes,
-- and new rows keep using it, so the extension must exist on every database: a fresh CI or developer database
-- as well as the servers, whose setup scripts already create it. Nothing happens where it is already installed.
CREATE EXTENSION IF NOT EXISTS pgcrypto;
