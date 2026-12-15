ALTER TABLE users ALTER COLUMN password DROP NOT NULL, ALTER COLUMN role DROP NOT NULL;
ALTER TABLE users ADD COLUMN issuer varchar(255), ADD COLUMN external_subject varchar(255),
    ADD COLUMN onboarding_complete boolean NOT NULL DEFAULT false;
ALTER TABLE users ADD CONSTRAINT users_identity_unique UNIQUE (issuer, external_subject),
    ADD CONSTRAINT users_identity_pair CHECK ((issuer IS NULL) = (external_subject IS NULL));
