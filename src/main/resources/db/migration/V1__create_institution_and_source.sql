CREATE TABLE institution (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name       VARCHAR(255) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uq_institution_name_lower ON institution (lower(name));

CREATE TABLE source (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    institution_id  BIGINT        NOT NULL REFERENCES institution (id),
    url             VARCHAR(2048) NOT NULL UNIQUE,
    active          BOOLEAN       NOT NULL DEFAULT TRUE,
    last_scraped_at TIMESTAMPTZ   NULL,
    last_status     VARCHAR(32)   NULL,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE INDEX idx_source_institution_id ON source (institution_id);
