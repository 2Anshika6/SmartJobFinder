#!/bin/sh
# Runs inside LocalStack once S3 is ready. Mirrors the real bucket's settings (Phase 7).
set -e
awslocal s3api create-bucket --bucket "${S3_BUCKET:-jobfit-resumes-dev}" \
  --create-bucket-configuration LocationConstraint="${AWS_DEFAULT_REGION:-ap-south-1}"
awslocal s3api put-bucket-versioning --bucket "${S3_BUCKET:-jobfit-resumes-dev}" \
  --versioning-configuration Status=Enabled
echo "bucket ready: ${S3_BUCKET:-jobfit-resumes-dev}"
