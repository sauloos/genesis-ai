# Fast image build, sourced by deploy/redeploy.sh. Do not run it directly.
#
# The full build (Dockerfile / Dockerfile.genesis-os) compiles in ACR and re-installs
# Chromium, Python and every jar on each deploy, because ACR keeps no layer cache. Here:
#   1. the boot jar is built on this machine and split into its Spring Boot layers;
#   2. the third-party jars + JRE + Chromium + Python packages go into a base image
#      "$APP_NAME-base:<hash>", built only when its inputs change (the hash covers them);
#   3. each deploy uploads only our own code (a few MB) and builds FROM that base.
# fast_build returns non-zero on any failure, and redeploy.sh then runs the full build.
#
# Needs: ACR_NAME, ACR_SERVER, APP_NAME, TAG, DOCKERFILE (set by redeploy.sh).

fast_build() {
  local variant task jar
  case "$DOCKERFILE" in
    Dockerfile)             variant=brands; task=":brands:app:bootJar"; jar="brands/app/build/libs/brands-app-0.0.1-SNAPSHOT.jar" ;;
    Dockerfile.genesis-os)  variant=os;     task=":os:app:bootJar";     jar="os/app/build/libs/os-app-0.0.1-SNAPSHOT.jar" ;;
    *) echo "  fast build: no fast path for $DOCKERFILE"; return 1 ;;
  esac
  command -v java >/dev/null || { echo "  fast build: java not found"; return 1; }

  local work rc
  work=$(mktemp -d "${TMPDIR:-/tmp}/genesis-fast.XXXXXX") || return 1
  _fast_build_in "$work" "$variant" "$task" "$jar"; rc=$?
  rm -rf "$work"
  return $rc
}

_fast_build_in() {
  local work="$1" variant="$2" task="$3" jar="$4"
  echo "  building $task locally..."
  ./gradlew "$task" -q || return 1
  java -Djarmode=tools -jar "$jar" extract --layers --launcher --destination "$work/layers" >/dev/null || return 1
  mkdir -p "$work/layers/snapshot-dependencies" || return 1

  # Base image: tagged by what goes into it.
  local base_ctx="$work/base" hash base_repo base_image
  mkdir -p "$base_ctx" || return 1
  mv "$work/layers/dependencies" "$work/layers/spring-boot-loader" "$base_ctx/" || return 1
  cp ingestion/requirements.txt "$base_ctx/requirements.txt" || return 1
  cp "deploy/fast/Dockerfile.base-$variant" "$base_ctx/Dockerfile" || return 1
  hash=$( (cd "$base_ctx" && find . -type f | LC_ALL=C sort | xargs shasum -a 256) | shasum -a 256 | cut -c1-16 ) || return 1
  base_repo="$APP_NAME-base"
  base_image="$ACR_SERVER/$base_repo:$hash"

  if az acr repository show-tags -n "$ACR_NAME" --repository "$base_repo" -o tsv 2>/dev/null | grep -qx "$hash"; then
    echo "  base image $base_repo:$hash is current"
  else
    # Built in ACR from the source (same small upload as the full build), not from the
    # extracted jars: a ~270 MB upload from a home connection dropped after half an hour.
    echo "  third-party jars or base setup changed: building base image $base_repo:$hash in ACR (one-off)..."
    az acr build -r "$ACR_NAME" -f "deploy/fast/Dockerfile.base-$variant" -t "$base_repo:$hash" . -o none || return 1
  fi

  # App image: our code only.
  local app_ctx="$work/app"
  mkdir -p "$app_ctx/app" || return 1
  cp -R "$work/layers/snapshot-dependencies/." "$work/layers/application/." "$app_ctx/app/" || return 1
  rsync -a --exclude .venv --exclude __pycache__ --exclude '*.egg-info' ingestion "$app_ctx/app/" || return 1
  if [ "$variant" = brands ]; then
    mkdir -p "$app_ctx/app/knowledge/layer1" && cp -R knowledge/layer1/modules "$app_ctx/app/knowledge/layer1/" || return 1
  else
    # Genesis OS ships only the product best-practice modules (asset types), not the agency methodology.
    mkdir -p "$app_ctx/app/knowledge/layer1/modules" && cp -R knowledge/layer1/modules/assets "$app_ctx/app/knowledge/layer1/modules/" || return 1
  fi
  cp deploy/fast/Dockerfile.app "$app_ctx/Dockerfile" || return 1
  echo "  uploading app layers ($(du -sh "$app_ctx" | cut -f1))..."
  az acr build -r "$ACR_NAME" -f "$app_ctx/Dockerfile" --build-arg "BASE=$base_image" \
    -t "$APP_NAME:$TAG" -t "$APP_NAME:latest" "$app_ctx" -o none || return 1
}
