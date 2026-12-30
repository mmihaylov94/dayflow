# shellcheck shell=bash
# Sourced by run.sh (full mode): .github/ci/staging-release.sh with fake gh, aws and docker commands.
section 'staging-release.sh with fake gh, aws and docker'

fakes="$work/fakes" release_repo="$work/release-repo"
mkdir -p "$fakes" "$release_repo"
# Each fake records its arguments; the answers come from variables.
cat > "$fakes/gh" << 'EOF'
#!/usr/bin/env bash
echo "gh $*" >> "$FAKE_CALLS"
case "$*" in
  *check_name=Android*) echo "${ANDROID-success}" ;;
  *check_name=Backend*) echo "${BACKEND-success}" ;;
  *deployment-branch-policies*) echo "${BRANCHES-branch main}" ;;
  *environments/staging*) [[ "${PROTECTION-true true}" != missing ]] || { echo 'gh: Not Found (HTTP 404)' >&2; exit 1; }; echo "${PROTECTION-true true}" ;;
  *) exit 64 ;;
esac
EOF
cat > "$fakes/aws" << 'EOF'
#!/usr/bin/env bash
echo "aws $*" >> "$FAKE_CALLS"
case "$1 $2" in
  'ecr describe-images')
    if [[ -n "${ECR_ERROR-}" ]]; then echo "An error occurred ($ECR_ERROR) when calling DescribeImages for $STAGING_BACKEND_REPOSITORY" >&2; exit 254; fi
    if [[ "${EXISTS-true}" == true || -e "$FAKE_CALLS.pushed" ]]; then printf 'sha256:%064d\n' 7; else echo 'An error occurred (ImageNotFoundException) when calling DescribeImages' >&2; exit 254; fi ;;
  'ecr get-login-password') echo registry-token ;;
  'ssm send-command')
    if [[ "${SEND-ok}" != ok ]]; then echo "An error occurred (AccessDeniedException): $STAGING_DEPLOY_ROLE_ARN may not" >&2; exit 254; fi
    echo 01234567-89ab-cdef-0123-456789abcdef ;;
  'ssm get-command-invocation')
    if [[ "${STATUS-Success}" == unreadable ]]; then echo 'An error occurred (ExpiredTokenException) for the role' >&2; exit 254; fi
    # The first answer is always "still running".
    if [[ -e "$FAKE_CALLS.asked" ]]; then echo "${STATUS-Success}"; else : > "$FAKE_CALLS.asked"; echo InProgress; fi ;;
  *) exit 64 ;;
esac
EOF
cat > "$fakes/docker" << 'EOF'
#!/usr/bin/env bash
echo "docker $*" >> "$FAKE_CALLS"
case "$1" in
  login) cat > /dev/null ;;
  push) [[ "${PUSH-ok}" == ok ]] || { echo "denied: $STAGING_BACKEND_REPOSITORY" >&2; exit 1; }; : > "$FAKE_CALLS.pushed" ;;
esac
EOF
printf '#!/usr/bin/env bash\nexit 0\n' > "$fakes/sleep"
chmod +x "$fakes"/*

(
  cd "$release_repo"
  g init -q
  echo 1 > a && g add a && g commit -q -m first
  g checkout -q -b topic && echo 2 > b && g add b && g commit -q -m topic
  g checkout -q main && g merge -q --no-ff -m merge topic
  mkdir -p source/infrastructure/staging
  echo 1 > source/infrastructure/staging/VERSION
  echo 'FROM scratch' > source/infrastructure/staging/backend.Dockerfile
)
merged="$(cd "$release_repo" && g rev-parse HEAD)"
unmerged="$(cd "$release_repo" && g rev-parse topic)" # in the history of main, but not a merge result
account="$(printf '4%.0s' {1..12})"

# release <expected status> <name> <command> [<NAME=value> ...]: the log is in $work/release.log.
release() {
  local expected="$1" name="$2" command="$3" status=0
  shift 3
  : > "$work/release.calls"
  : > "$work/release.output"
  rm -f "$work/release.calls".*
  (
    cd "$release_repo"
    env PATH="$fakes:$PATH" FAKE_CALLS="$work/release.calls" GITHUB_OUTPUT="$work/release.output" GITHUB_REPOSITORY=owner/name \
      GITHUB_EVENT_NAME=workflow_dispatch GITHUB_REF=refs/heads/main REVISION="$merged" CONFIRM=deploy-staging \
      HAS_REGION=true HAS_DEPLOY_ROLE_ARN=true HAS_BACKEND_REPOSITORY=true HAS_INSTANCE_ID=true HAS_DEPLOY_DOCUMENT=true \
      STAGING_REGION=eu-west-1 STAGING_DEPLOY_ROLE_ARN="arn:aws:iam::$account:role/deploy" STAGING_INSTANCE_ID=i-0123456789abcdef0 \
      STAGING_BACKEND_REPOSITORY="$account.dkr.ecr.eu-west-1.amazonaws.com/dayflow-staging-backend" STAGING_DEPLOY_DOCUMENT=dayflow-staging-deploy \
      DIGEST="sha256:$(printf '%064d' 7)" POLL_ATTEMPTS=3 "$@" bash "$ci_dir/staging-release.sh" "$command"
  ) > "$work/release.log" 2>&1 || status=$?
  check "release: $name" "$expected" "$status"
  # Only the mask commands may name the account; GitHub does not print those.
  check "release: $name: the log holds no identifier" 0 \
    "$(grep -v '^::add-mask::' "$work/release.log" | grep -c -E "$account|i-0123456789|registry-token" || true)"
}
says() { check "release: says \"$1\"" true "$(grep -q -F -- "$1" "$work/release.log" && echo true || echo false)"; }
called() { grep -c -E -- "$1" "$work/release.calls" || true; }

release 0 'a merged revision with a protected environment' verify
check 'release: verify calls neither AWS nor Docker' 0 "$(called '^(aws|docker) ')"
release 1 'another branch' verify GITHUB_REF=refs/heads/topic; says 'on main'
release 1 'a push' verify GITHUB_EVENT_NAME=push; says 'manual start'
release 1 'no confirmation' verify CONFIRM=yes; says 'the confirmation must be'
release 1 'a commit of a merged branch' verify REVISION="$unmerged"; says 'was not merged into main'
release 1 'a short revision' verify REVISION="${merged:0:12}"; says 'full commit ID'
release 1 'a failed required check' verify BACKEND=failure; says '"Backend checks" did not succeed'
release 1 'a repeated check that failed once' verify ANDROID=failure,success; says '"Android checks" did not succeed'
release 1 'a required check that never ran' verify ANDROID=; says 'not run'
release 1 'no environment' verify PROTECTION=missing; says 'does not exist'
release 1 'no required reviewer' verify PROTECTION='false true'; says 'no required reviewer'
release 1 'an environment for every branch' verify PROTECTION='true false'; says 'selected branches'
release 1 'an environment for more than main' verify BRANCHES='branch main,branch release/*'; says 'main only'
release 1 'a tag rule named main' verify BRANCHES='tag main'; says 'main only'
release 1 'a missing setting' verify HAS_INSTANCE_ID=false; says 'STAGING_INSTANCE_ID is missing'

release 0 'complete settings' settings
release 1 'a registry in another region' settings STAGING_REGION=eu-north-1; says 'STAGING_BACKEND_REPOSITORY is missing or invalid'
release 1 'an invalid instance' settings STAGING_INSTANCE_ID='*'; says 'STAGING_INSTANCE_ID is missing or invalid'

release 0 'an existing image is used again' image
check 'release: an existing image is not built or pushed' 0 "$(called '^docker ')"
check 'release: the digest is an output' "digest=sha256:$(printf '%064d' 7)" "$(< "$work/release.output")"
release 0 'a new image' image EXISTS=false
check 'release: the image carries revision and bundle version' 1 "$(called "^docker build --provenance=false .*REVISION=$merged --build-arg BUNDLE=1 .* source\$")"
check 'release: the image is pushed under its revision' 1 "$(called "^docker push --quiet .*/dayflow-staging-backend:$merged\$")"
check 'release: the registry session ends' 1 "$(called '^docker logout ')"
release 1 'an unreadable registry builds nothing' image ECR_ERROR=AccessDeniedException; says '(AccessDeniedException)'
check 'release: no build after a registry error' 0 "$(called '^docker ')"
release 1 'a failed push' image EXISTS=false PUSH=no; says 'could not be pushed'
check 'release: no digest after a failed push' '' "$(< "$work/release.output")"

release 0 'a deployment that succeeds' deploy
check 'release: only the restricted document, with digest and revision' 1 \
  "$(called "^aws ssm send-command .*--document-name dayflow-staging-deploy .*--parameters \\{\"digest\":\\[\"sha256:[0-9a-f]{64}\"\\],\"revision\":\\[\"$merged\"\\]\\} ")"
check 'release: it asked until the command had ended' 2 "$(called '^aws ssm get-command-invocation .*--query Status ')"
release 1 'a deployment that fails' deploy STATUS=Failed; says 'ended with Failed'
release 1 'a deployment that never ends' deploy STATUS=InProgress; says 'no result in time'
release 1 'a status that stays unreadable' deploy STATUS=unreadable POLL_ATTEMPTS=40; says '(ExpiredTokenException)'
release 1 'a refused start' deploy SEND=no; says '(AccessDeniedException)'
release 1 'no digest' deploy DIGEST=; says 'digest is missing'
release 2 'an unknown command' other
