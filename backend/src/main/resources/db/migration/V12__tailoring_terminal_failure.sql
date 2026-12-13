ALTER TABLE resume_variant DROP CONSTRAINT ck_resume_variant_claim_guard;
ALTER TABLE resume_variant ADD CONSTRAINT ck_resume_variant_claim_guard
    CHECK (claim_guard_status IN ('PENDING', 'PASSED', 'REJECTED', 'FAILED'));
