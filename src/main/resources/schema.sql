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

ALTER TABLE accounts ADD COLUMN IF NOT EXISTS channel_name varchar(64);
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS handle varchar(32);
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS bio varchar(500) NOT NULL DEFAULT '';
UPDATE accounts SET channel_name = display_name, handle = 'sf_' || left(username, 12)
WHERE handle IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS channel_handle ON accounts(lower(handle));

CREATE TABLE IF NOT EXISTS subscriptions (
    viewer varchar(32) REFERENCES accounts ON DELETE CASCADE,
    channel varchar(32) REFERENCES accounts ON DELETE CASCADE,
    PRIMARY KEY (viewer, channel),
    CHECK (viewer <> channel)
);
CREATE INDEX IF NOT EXISTS channel_subscribers ON subscriptions(channel);

CREATE TABLE IF NOT EXISTS video_actions (
    video_id uuid REFERENCES videos ON DELETE CASCADE,
    viewer varchar(32) REFERENCES accounts ON DELETE CASCADE,
    kind text CHECK (kind IN ('LIKE','REPOST','SAVE','VIEW')),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (video_id, viewer, kind)
);

CREATE TABLE IF NOT EXISTS comments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    video_id uuid NOT NULL REFERENCES videos ON DELETE CASCADE,
    writer varchar(32) NOT NULL REFERENCES accounts ON DELETE CASCADE,
    parent uuid REFERENCES comments ON DELETE CASCADE,
    body varchar(2000),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS discussion ON comments(video_id, created_at);

CREATE OR REPLACE VIEW published_videos AS
    SELECT v.id, v.author FROM videos v JOIN accounts a ON a.username = v.author
    WHERE v.status = 'READY' AND v.shared_at IS NOT NULL AND NOT v.restricted AND NOT a.blocked;
CREATE INDEX IF NOT EXISTS comment_replies ON comments(parent);

ALTER TABLE accounts ADD COLUMN IF NOT EXISTS avatar bytea;
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS banner bytea;
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS art_version bigint NOT NULL DEFAULT 0;
ALTER TABLE videos ADD COLUMN IF NOT EXISTS thumbnail bytea;
ALTER TABLE videos ADD COLUMN IF NOT EXISTS description varchar(5000) NOT NULL DEFAULT '';
ALTER TABLE videos ADD COLUMN IF NOT EXISTS cover_version bigint NOT NULL DEFAULT 0;
