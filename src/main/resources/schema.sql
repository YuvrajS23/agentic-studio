-- Agentic Studio schema (PostgreSQL; also runs on H2 in MODE=PostgreSQL for tests).
-- Domain ids (EP-1, SH-1, CHAR-001, ...) are only unique inside a project, so every
-- child table is keyed by (project_id, id). Idempotent: safe to run on every startup.

CREATE TABLE IF NOT EXISTS projects (
    id          VARCHAR(64) PRIMARY KEY,
    premise     TEXT        NOT NULL,
    created_at  TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ---------------------------------------------------------------- Story Bible

CREATE TABLE IF NOT EXISTS assets (
    project_id      VARCHAR(64)  NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    id              VARCHAR(64)  NOT NULL,
    type            VARCHAR(16)  NOT NULL CHECK (type IN ('CHARACTER', 'LOCATION', 'PROP')),
    canonical_name  VARCHAR(255) NOT NULL,
    visual_profile  TEXT         NOT NULL,
    height_cm       INTEGER      CHECK (height_cm > 0),
    ref_image_url   TEXT,
    seed            BIGINT,
    locked          BOOLEAN      NOT NULL DEFAULT FALSE,
    version         INTEGER      NOT NULL DEFAULT 1 CHECK (version >= 1),  -- optimistic lock
    PRIMARY KEY (project_id, id),
    CHECK (NOT locked OR (ref_image_url IS NOT NULL AND seed IS NOT NULL))
);

-- Every name an asset answers to (canonical name included), normalized (trim + lower-case).
-- The primary key makes the database itself reject two assets claiming the same name.
CREATE TABLE IF NOT EXISTS asset_aliases (
    project_id        VARCHAR(64)  NOT NULL,
    normalized_alias  VARCHAR(255) NOT NULL,
    asset_id          VARCHAR(64)  NOT NULL,
    alias             VARCHAR(255) NOT NULL,
    is_canonical      BOOLEAN      NOT NULL DEFAULT FALSE,
    PRIMARY KEY (project_id, normalized_alias),
    FOREIGN KEY (project_id, asset_id) REFERENCES assets (project_id, id) ON DELETE CASCADE
);

-- ---------------------------------------------------------------- Screenplay

CREATE TABLE IF NOT EXISTS episodes (
    project_id      VARCHAR(64)  NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    id              VARCHAR(64)  NOT NULL,
    episode_number  INTEGER      NOT NULL CHECK (episode_number > 0),
    title           VARCHAR(255) NOT NULL,
    PRIMARY KEY (project_id, id)
);

CREATE TABLE IF NOT EXISTS scenes (
    project_id    VARCHAR(64)  NOT NULL,
    id            VARCHAR(64)  NOT NULL,
    episode_id    VARCHAR(64)  NOT NULL,
    scene_number  INTEGER      NOT NULL CHECK (scene_number > 0),
    location_ref  VARCHAR(255) NOT NULL,
    summary       TEXT         NOT NULL,
    PRIMARY KEY (project_id, id),
    FOREIGN KEY (project_id, episode_id) REFERENCES episodes (project_id, id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS shots (
    project_id          VARCHAR(64) NOT NULL,
    id                  VARCHAR(64) NOT NULL,
    scene_id            VARCHAR(64) NOT NULL,
    sequence_number     INTEGER     NOT NULL CHECK (sequence_number > 0),
    action_description  TEXT        NOT NULL,
    camera_direction    TEXT        NOT NULL,
    PRIMARY KEY (project_id, id),
    FOREIGN KEY (project_id, scene_id) REFERENCES scenes (project_id, id) ON DELETE CASCADE
);

-- Asset names exactly as the screenplay wrote them; resolved through asset_aliases at render time.
CREATE TABLE IF NOT EXISTS shot_asset_refs (
    project_id  VARCHAR(64)  NOT NULL,
    shot_id     VARCHAR(64)  NOT NULL,
    ordinal     INTEGER      NOT NULL,
    ref_name    VARCHAR(255) NOT NULL,
    PRIMARY KEY (project_id, shot_id, ordinal),
    FOREIGN KEY (project_id, shot_id) REFERENCES shots (project_id, id) ON DELETE CASCADE
);

-- ---------------------------------------------------------------- Storyboards & videos

-- The current frame for each shot. previous_frame_url carries the continuity chain;
-- status flips to STALE when an asset the frame was rendered with is revised.
CREATE TABLE IF NOT EXISTS storyboard_frames (
    project_id          VARCHAR(64) NOT NULL,
    shot_id             VARCHAR(64) NOT NULL,
    episode_id          VARCHAR(64) NOT NULL,
    ordinal             INTEGER     NOT NULL,
    sequence_number     INTEGER     NOT NULL CHECK (sequence_number > 0),
    grounded_prompt     TEXT        NOT NULL,
    image_url           TEXT        NOT NULL,
    previous_frame_url  TEXT,
    status              VARCHAR(16) NOT NULL CHECK (status IN ('GENERATED', 'STALE')),
    PRIMARY KEY (project_id, shot_id),
    FOREIGN KEY (project_id, shot_id) REFERENCES shots (project_id, id) ON DELETE CASCADE,
    FOREIGN KEY (project_id, episode_id) REFERENCES episodes (project_id, id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_storyboard_frames_episode
    ON storyboard_frames (project_id, episode_id, ordinal);

-- Which version of each asset a frame was rendered with.
CREATE TABLE IF NOT EXISTS frame_asset_versions (
    project_id     VARCHAR(64) NOT NULL,
    shot_id        VARCHAR(64) NOT NULL,
    asset_id       VARCHAR(64) NOT NULL,
    asset_version  INTEGER     NOT NULL,
    PRIMARY KEY (project_id, shot_id, asset_id),
    FOREIGN KEY (project_id, shot_id) REFERENCES storyboard_frames (project_id, shot_id) ON DELETE CASCADE,
    FOREIGN KEY (project_id, asset_id) REFERENCES assets (project_id, id)
);

-- Reverse lookup (asset -> frames that used it): lets an asset revision find and
-- invalidate only its dependent frames without scanning every storyboard.
CREATE INDEX IF NOT EXISTS idx_frame_asset_versions_asset
    ON frame_asset_versions (project_id, asset_id, asset_version);

CREATE TABLE IF NOT EXISTS episode_videos (
    project_id        VARCHAR(64) NOT NULL,
    episode_id        VARCHAR(64) NOT NULL,
    video_url         TEXT        NOT NULL,
    duration_seconds  INTEGER     NOT NULL CHECK (duration_seconds > 0),
    PRIMARY KEY (project_id, episode_id),
    FOREIGN KEY (project_id, episode_id) REFERENCES episodes (project_id, id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS episode_video_shots (
    project_id  VARCHAR(64) NOT NULL,
    episode_id  VARCHAR(64) NOT NULL,
    ordinal     INTEGER     NOT NULL,
    shot_id     VARCHAR(64) NOT NULL,
    PRIMARY KEY (project_id, episode_id, ordinal),
    FOREIGN KEY (project_id, episode_id) REFERENCES episode_videos (project_id, episode_id) ON DELETE CASCADE
);
