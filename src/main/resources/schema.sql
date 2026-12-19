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
