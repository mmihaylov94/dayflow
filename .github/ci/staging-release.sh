#!/usr/bin/env bash
# The steps of .github/workflows/deploy-staging.yml. The log is public: no command output of the
# host, no identifier of the AWS account and no error text of AWS is printed, only error codes.
#
# Usage: staging-release.sh verify     Job "verify": may this revision be released at all? No AWS.
#        staging-release.sh settings   Job "release", before it asks for credentials.
#        staging-release.sh image      Builds and pushes the image of source/, or finds the existing one.
#        staging-release.sh deploy     Runs bin/deploy.sh on the host and waits for its result.
# Every value comes from the environment, which the workflow sets.
set -euo pipefail
case "$-" in *x*) echo 'staging release: refusing to run with tracing.' >&2; exit 2 ;; esac

fail() { echo "::error::Staging release: $*" >&2; exit 1; }
bounded() { timeout --kill-after=10 "$@"; }
errors="$(mktemp)"
trap 'rm -f "$errors"' EXIT
# aws_failed <what>: names only the error code, because the message can hold identifiers.
aws_failed() { fail "$1 failed ($(sed -nE 's/.*\(([A-Za-z.]+)\).*/\1/p' "$errors" | head -n 1))"; }

[[ "${REVISION:-}" =~ ^[0-9a-f]{40}$ ]] || fail 'the revision must be a full commit ID (40 hex digits)'

verify() {
  [[ "${GITHUB_EVENT_NAME:-}" == workflow_dispatch ]] || fail 'only a manual start is allowed'
  [[ "${GITHUB_REF:-}" == refs/heads/main ]] || fail 'start this workflow on main'
  [[ "${CONFIRM:-}" == deploy-staging ]] || fail 'the confirmation must be: deploy-staging'
  local name conclusions protection branches api="repos/$GITHUB_REPOSITORY"
  [[ "$(git rev-list --first-parent HEAD | grep -cxF "$REVISION" || true)" == 1 ]] || fail 'the revision was not merged into main'
  for name in 'Android checks' 'Backend checks'; do
    conclusions="$(bounded 60 gh api --method GET "$api/commits/$REVISION/check-runs" -f "check_name=$name" -f filter=latest -f per_page=100 \
      --jq '[.check_runs[] | select(.app.slug == "github-actions") | .conclusion // .status] | unique | join(",")')" || fail "\"$name\" could not be read"
    [[ "$conclusions" == success ]] || fail "\"$name\" did not succeed on this revision (${conclusions:-not run})"
  done
  # GitHub creates a missing environment without any protection when a job first names it.
  protection="$(bounded 60 gh api "$api/environments/staging" \
    --jq '"\([.protection_rules[]? | select(.type == "required_reviewers") | .reviewers[]?] | length > 0) \(.deployment_branch_policy.custom_branch_policies == true)"')" \
    || fail 'the environment "staging" does not exist or could not be read'
  [[ "${protection% *}" == true ]] || fail 'the environment "staging" has no required reviewer'
  [[ "${protection#* }" == true ]] || fail 'the environment "staging" is not limited to selected branches'
  branches="$(bounded 60 gh api "$api/environments/staging/deployment-branch-policies" --jq '[.branch_policies[] | "\(.type // "branch") \(.name)"] | join(",")')" \
    || fail 'the branch rule of the environment could not be read'
  [[ "$branches" == 'branch main' ]] || fail 'the environment "staging" must allow main only'
  for name in REGION DEPLOY_ROLE_ARN BACKEND_REPOSITORY INSTANCE_ID DEPLOY_DOCUMENT; do
    local present="HAS_$name"
    [[ "${!present:-}" == true ]] || fail "the repository secret STAGING_$name is missing"
  done
  echo "Revision $REVISION may be released."
}

settings() {
  valid() { [[ "${!1:-}" =~ $2 ]] || fail "the repository secret $1 is missing or invalid"; }
  valid STAGING_REGION '^[a-z]{2}(-[a-z]+)+-[0-9]$'
  valid STAGING_DEPLOY_ROLE_ARN '^arn:aws[a-z-]*:iam::[0-9]{12}:role/[A-Za-z0-9+=,.@_/-]+$'
  valid STAGING_BACKEND_REPOSITORY "^[0-9]{12}\.dkr\.ecr\.$STAGING_REGION\.amazonaws\.com/[a-z0-9][a-z0-9._/-]*$"
  valid STAGING_INSTANCE_ID '^i-[0-9a-f]{8,17}$'
  valid STAGING_DEPLOY_DOCUMENT '^[A-Za-z0-9_.-]{3,128}$'
  # Whole secrets are masked already; these are parts of them.
  echo "::add-mask::${STAGING_BACKEND_REPOSITORY%%.*}"
  echo "::add-mask::${STAGING_BACKEND_REPOSITORY%%/*}"
  echo 'The settings are complete.'
}

# The digest of the image with this revision as its tag; nothing when there is none.
image_digest() {
  bounded 60 aws ecr describe-images --region "$STAGING_REGION" --repository-name "${STAGING_BACKEND_REPOSITORY#*/}" \
    --image-ids "imageTag=$REVISION" --query 'imageDetails[0].imageDigest' --output text 2> "$errors" \
    || grep -q 'ImageNotFoundException' "$errors" || aws_failed 'reading the registry'
}

image() {
  local digest registry="${STAGING_BACKEND_REPOSITORY%%/*}" reference="$STAGING_BACKEND_REPOSITORY:$REVISION" bundle=source/infrastructure/staging
  digest="$(image_digest)" || exit 1
  if [[ -z "$digest" ]]; then
    [[ -s "$bundle/VERSION" && -s "$bundle/backend.Dockerfile" ]] || fail 'this revision is older than the staging files, so no image can be built from it'
    # One plain manifest, so the digest names the image itself.
    bounded 1200 docker build --provenance=false --progress plain --file "$bundle/backend.Dockerfile" --build-arg "REVISION=$REVISION" \
      --build-arg "BUNDLE=$(tr -d '\r\n' < "$bundle/VERSION")" --tag "dayflow-backend:$REVISION" source || fail 'the image could not be built'
    bounded 60 aws ecr get-login-password --region "$STAGING_REGION" 2> "$errors" \
      | bounded 60 docker login --username AWS --password-stdin "$registry" > /dev/null 2>&1 || aws_failed 'the registry login'
    docker tag "dayflow-backend:$REVISION" "$reference"
    bounded 900 docker push --quiet "$reference" > /dev/null 2>&1 || { docker logout "$registry" > /dev/null 2>&1; fail 'the image could not be pushed'; }
    docker logout "$registry" > /dev/null 2>&1 || true
    digest="$(image_digest)" || exit 1
    echo 'The image was built and pushed.'
  else
    echo 'The image of this revision exists already and is used again.'
  fi
  [[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || fail 'the registry returned no digest'
  echo "digest=$digest" >> "$GITHUB_OUTPUT"
  echo "Image digest: $digest"
}

deploy() {
  [[ "${DIGEST:-}" =~ ^sha256:[0-9a-f]{64}$ ]] || fail 'the image digest is missing'
  local command status='' unread=0 attempt
  # The host must take the command within 2 minutes; the document ends it after 45.
  command="$(bounded 60 aws ssm send-command --region "$STAGING_REGION" --document-name "$STAGING_DEPLOY_DOCUMENT" --instance-ids "$STAGING_INSTANCE_ID" \
    --timeout-seconds 120 --parameters "{\"digest\":[\"$DIGEST\"],\"revision\":[\"$REVISION\"]}" --query Command.CommandId --output text 2> "$errors")" \
    || aws_failed 'starting the deployment'
  [[ "$command" =~ ^[0-9a-f-]{36}$ ]] || fail 'AWS returned no command ID; look at the host before you try again'
  echo 'The host runs the deployment.'
  for ((attempt = 0; attempt < ${POLL_ATTEMPTS:-290}; attempt++)); do
    sleep 10
    # Only the status: the output stays on the host.
    if status="$(bounded 30 aws ssm get-command-invocation --region "$STAGING_REGION" --command-id "$command" --instance-id "$STAGING_INSTANCE_ID" \
      --query Status --output text 2> "$errors")"; then unread=0; else status=''; unread=$((unread + 1)); fi
    case "$status" in
      Success) echo "Revision $REVISION is serving."; return 0 ;;
      Failed | TimedOut | Cancelled) fail "the deployment ended with $status; the alert and the journal on the host tell what happened" ;;
    esac
    ((unread < 30)) || aws_failed 'reading the status'
  done
  fail 'no result in time; the deployment may still be running, so look at the host before you try again'
}

case "${1:-}" in
  verify | settings | image | deploy) "$1" ;;
  *) echo 'usage: staging-release.sh verify | settings | image | deploy' >&2; exit 2 ;;
esac
