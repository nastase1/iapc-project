-- Apply only to a disposable PostgreSQL 16 database before running the read-only integration test.
CREATE EXTENSION IF NOT EXISTS vector;
CREATE TABLE public.vector_store (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    content text,
    metadata json,
    embedding vector(1536)
);
CREATE INDEX ON public.vector_store USING hnsw (embedding vector_cosine_ops);

INSERT INTO public.vector_store (content, metadata, embedding)
SELECT content,
       ('{"tenant_id":"school-a","org_unit":"compliance","access_level":"PUBLIC",
          "doc_id":"policy","version":"1.0","source":"fixture.pdf","page":4,"is_latest":true,
          "valid_from":"2025-02-02T01:04:05Z"}'::jsonb
        || jsonb_build_object('chunk_index', chunk_index) || overrides::jsonb)::json,
       (ARRAY[x, y] || array_fill(0::real, ARRAY[1534]))::vector
FROM (VALUES
    (0,  'best allowed',      1::real,   0::real, '{}'),
    (1,  'second allowed',    1,         1,       '{}'),
    (2,  'outside top k',     0,         1,       '{}'),
    (10, 'another tenant',    1,         0,       '{"tenant_id":"school-b"}'),
    (11, 'another org unit',  1,         0,       '{"org_unit":"finance"}'),
    (12, 'restricted',        1,         0,       '{"access_level":"RESTRICTED"}'),
    (13, 'string page',       1,         0,       '{"page":"4"}'),
    (14, 'string latest',     1,         0,       '{"is_latest":"true"}'),
    (15, 'bad timestamp',     1,         0,       '{"valid_from":"not a timestampZ"}'),
    (16, 'different instant', 1,         0,       '{"valid_from":"2025-02-02T03:04:05Z"}'),
    (17, 'different source',  1,         0,       '{"source":"other.pdf"}'),
    (18, 'different version', 1,         0,       '{"version":"2.0"}'),
    (19, 'different doc',     1,         0,       '{"doc_id":"other"}'),
    (20, 'missing access',    1,         0,       '{"access_level":null}')
) AS fixtures(chunk_index, content, x, y, overrides);
