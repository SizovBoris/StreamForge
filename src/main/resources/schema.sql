CREATE TABLE IF NOT EXISTS videos (
    id uuid PRIMARY KEY,
    title varchar(120) NOT NULL,
    bytes bigint NOT NULL CHECK (bytes > 0),
    status text NOT NULL CHECK (status IN ('QUEUED','AVAILABLE','PROCESSING','READY','FAILED','DELETED')),
    attempt integer NOT NULL DEFAULT 1,
    progress integer NOT NULL DEFAULT 0 CHECK (progress BETWEEN 0 AND 100),
    duration double precision,
    qualities text,
    error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz
);

CREATE INDEX IF NOT EXISTS video_queue ON videos(status, created_at);

CREATE TABLE IF NOT EXISTS history (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    video_id uuid NOT NULL REFERENCES videos ON DELETE CASCADE,
    attempt integer NOT NULL,
    status text NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE OR REPLACE FUNCTION record_status() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' OR OLD.status <> NEW.status THEN
        INSERT INTO history(video_id, attempt, status) VALUES (NEW.id, NEW.attempt, NEW.status);
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE TRIGGER video_state AFTER INSERT OR UPDATE ON videos
    FOR EACH ROW EXECUTE FUNCTION record_status();

CREATE TABLE IF NOT EXISTS accounts (
    username varchar(32) PRIMARY KEY,
    encoded_password text NOT NULL,
    email varchar(254) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- Keep the existing foreign key as an internal identifier across upgrades.
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS display_name varchar(64);
UPDATE accounts SET display_name = username WHERE display_name IS NULL;
ALTER TABLE accounts ALTER COLUMN display_name SET NOT NULL;
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS role text NOT NULL DEFAULT 'USER'
    CHECK (role IN ('USER', 'MODERATOR', 'ADMIN'));
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS blocked boolean NOT NULL DEFAULT false;
CREATE UNIQUE INDEX IF NOT EXISTS account_email ON accounts(lower(email));
ALTER TABLE videos ADD COLUMN IF NOT EXISTS author varchar(32) REFERENCES accounts;
CREATE INDEX IF NOT EXISTS video_author ON videos(author, created_at DESC);
ALTER TABLE videos ADD COLUMN IF NOT EXISTS shared_at timestamptz;
ALTER TABLE videos ADD COLUMN IF NOT EXISTS restricted boolean NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS moderation_log (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor varchar(32) NOT NULL REFERENCES accounts,
    action text NOT NULL,
    target text NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now()
);
