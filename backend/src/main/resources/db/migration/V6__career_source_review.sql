-- Phase 4a: resolved portals are candidates until a human approves them. Nothing is scraped from a PENDING source.
ALTER TABLE career_source DROP CONSTRAINT ck_career_source_vendor;
ALTER TABLE career_source ADD CONSTRAINT ck_career_source_vendor CHECK (ats_vendor IN
    ('GREENHOUSE', 'LEVER', 'ASHBY', 'WORKDAY', 'SMARTRECRUITERS', 'ICIMS', 'SUCCESSFACTORS',
     'ORACLE', 'EIGHTFOLD', 'DARWINBOX', 'CUSTOM', 'UNKNOWN'));

ALTER TABLE career_source
    ADD COLUMN board_token   varchar(200),
    ADD COLUMN review_status varchar(10) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN confidence    varchar(10),
    ADD COLUMN evidence      text,
    ADD CONSTRAINT ck_career_source_review CHECK (review_status IN ('PENDING', 'APPROVED', 'REJECTED')),
    ADD CONSTRAINT ck_career_source_confidence CHECK (confidence IN ('HIGH', 'MEDIUM', 'LOW'));

CREATE INDEX ix_career_source_review ON career_source (review_status);
