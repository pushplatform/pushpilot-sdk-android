#!/usr/bin/env bash
# ./scripts/publish-maven.sh [--check | --prepared]
set -euo pipefail

fail() { printf '%s\n' "$*" >&2; exit 1; }
mode=${1:-}
[[ $# -le 1 ]] || fail 'Use --check or --prepared.'
case "$mode" in ''|--prepared|--check) ;; *) fail "Unknown option: $mode" ;; esac

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
repo=pushplatform/pushpilot-sdk-android
export GH_HOST=github.com
remote="https://github.com/$repo.git"
sdk_version=$(tr -d '\r\n' < VERSION)
[[ $sdk_version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail 'Invalid VERSION.'
tag="v$sdk_version"
coordinate="ru/pushplatform/sdk-android/$sdk_version"
staging="$root/build/maven-repository"
source_commit=$(git rev-parse HEAD)
work=$(mktemp -d "${TMPDIR:-/tmp}/pushpilot-android-maven.XXXXXX")
repository="$work/maven"
assets="$work/assets"
mkdir "$assets"

# Use the original commit for a retry, even after main has advanced.
refs=$(git ls-remote "$remote" refs/heads/main refs/heads/maven "refs/tags/$tag" "refs/tags/$tag^{}")
ref_sha() { awk -v ref="$1" '$2 == ref { print $1 }' <<<"$refs"; }
main=$(ref_sha refs/heads/main)
[[ -n $main ]] || fail 'Remote main not found.'
if [[ -n $(ref_sha refs/heads/maven) ]]; then
    git clone --quiet --single-branch --branch maven "$remote" "$repository"
else
    git init -q -b maven "$repository"
    git -C "$repository" remote add origin "$remote"
fi

existing=false
if [[ -e "$repository/$coordinate" ]]; then
    existing=true
    created=$(git -C "$repository" log -1 --format=%H --diff-filter=A -- "$coordinate/sdk-android-$sdk_version.aar")
    [[ -n $created ]] || fail "Incomplete Maven version $sdk_version. Refusing to overwrite."
    source_commit=$(git -C "$repository" show "$created:README.md" |
        awk -v prefix="https://github.com/$repo/commit/" '$1=="Source:" && index($2,prefix)==1 {print substr($2,length(prefix)+1)}')
    [[ $source_commit =~ ^[0-9a-f]{40}$ ]] || fail 'Cannot determine original Maven source commit.'
    git merge-base --is-ancestor "$source_commit" "$main" || fail 'Source commit not in main. Fetch main and retry.'
    [[ $(git show "$source_commit:VERSION") == "$sdk_version" ]] || fail 'Maven source version mismatch.'
    echo "Maven $sdk_version already published from $source_commit. Reusing the original artifacts."
else
    [[ $main == "$source_commit" ]] || fail 'Push the release commit to main first.'
    [[ -z $(git status --porcelain --untracked-files=no) ]] || fail 'Commit source and publication changes first.'
fi

check_tag() {
    target=$(ref_sha "refs/tags/$tag^{}")
    target=${target:-$(ref_sha "refs/tags/$tag")}
    local_target=$(git rev-parse --verify -q "refs/tags/$tag^{commit}" || true)
    for sha in "$target" "$local_target"; do
        [[ -z $sha || $sha == "$source_commit" ]] || fail "Conflicting $tag at $sha. Refusing to move it."
    done
}
check_tag

api() {
    if [[ $mode == --check ]]; then
        curl -fsSL --retry 2 --max-time 30 "https://api.github.com/repos/$repo/$1"
    else
        gh api "repos/$repo/$1"
    fi
}

wait_ci() {
    local ref=$1 state attempt
    for ((attempt=0; attempt<24; attempt++)); do
        state=$(api "actions/workflows/ci.yml/runs?branch=$ref&event=push&head_sha=$source_commit&per_page=1" |
            python3 -c 'import json,sys
runs=json.load(sys.stdin)["workflow_runs"]
if runs:
    run=runs[0]
    if run["head_sha"] != sys.argv[1]: raise SystemExit("CI commit mismatch")
    print(run["id"], run["conclusion"] or run["status"])' "$source_commit")
        [[ -z $state && $mode != --check ]] || break
        sleep 5
    done
    [[ -n $state ]] || fail "No CI run for $ref yet. Retry this command later."
    echo "CI $ref — $state"
    case "${state#* }" in
        success) ;;
        queued|waiting|pending|requested|in_progress)
            [[ $mode == --check ]] || gh run watch "${state%% *}" --repo "$repo" --interval 15 --exit-status ;;
        *) fail "Fix or rerun https://github.com/$repo/actions/runs/${state%% *} before retrying." ;;
    esac
}

collect_assets() {
    local folder=$1 file
    for file in "sdk-android-$sdk_version".{aar,pom,module} "sdk-android-$sdk_version"-{sources,javadoc}.jar; do
        [[ -s "$folder/$file" && -s "$folder/$file.sha256" ]] || fail "Missing $file or its SHA-256."
        [[ $(shasum -a 256 "$folder/$file" | awk '{print $1}') == $(awk '{print $1}' "$folder/$file.sha256") ]] ||
            fail "Checksum mismatch for $file."
        cp "$folder/$file" "$assets/"
    done
    (cd "$assets" && shasum -a 256 sdk-* > SHA256SUMS)
    echo 'Verified five Maven artifacts and prepared SHA256SUMS.'
}

if [[ $mode != --check ]]; then
    command -v gh >/dev/null || fail 'Install GitHub CLI with brew install gh.'
    if ! gh auth status --hostname github.com >/dev/null 2>&1; then
        gh auth login --hostname github.com --web --git-protocol https
    fi
    [[ $(gh api "repos/$repo" --jq '.permissions.push') == true ]] || fail "GitHub write access required for $repo."
fi
if [[ $existing == true ]]; then collect_assets "$repository/$coordinate"; fi
title="PushPilot Android SDK $sdk_version"
git show "$source_commit:CHANGELOG.md" | awk -v version="$sdk_version" '/^# / {active=($2==version); next} active {print}' > "$work/notes"
printf '\nAndroid SDK · `ru.pushplatform:sdk-android:%s`\n\n[Установка](https://github.com/%s/blob/%s/README.md)\n' "$sdk_version" "$repo" "$tag" >> "$work/notes"

# Include drafts so an interrupted upload can resume without changing existing files.
release_state() {
    api 'releases?per_page=100' | python3 -c '
import hashlib,json,sys
from pathlib import Path
tag,title,folder = sys.argv[1:]
releases = [r for r in json.load(sys.stdin) if r["tag_name"] == tag]
if not releases:
    print("missing")
    sys.exit(0)
if len(releases)!=1 or releases[0]["prerelease"]:
    raise SystemExit("Check conflicting releases on GitHub")
r=releases[0]
if r["draft"] and r["name"]!=title:
    raise SystemExit("A different draft already exists. Review it on GitHub.")
uploaded = {a["name"]: a for a in r["assets"]}
missing = []
for p in sorted(Path(folder).iterdir()):
    asset=uploaded.get(p.name)
    if not asset:
        missing.append(p.name)
        continue
    digest=asset.get("digest")
    if (asset["state"]!="uploaded" or asset["size"]!=p.stat().st_size or
        (digest and digest!="sha256:"+hashlib.sha256(p.read_bytes()).hexdigest())):
        raise SystemExit("Refusing to overwrite conflicting asset "+p.name)
print("draft" if r["draft"] else "published", *missing)
' "$tag" "$title" "$assets"
}
state=$(release_state)
echo "GitHub Release $tag — $state"
if [[ $state != missing ]]; then
    [[ $existing == true && -n $target ]] || fail 'Existing GitHub release lacks Maven artifacts or tag.'
    if [[ $state == published ]]; then echo "https://github.com/$repo/releases/tag/$tag"; exit 0; fi
fi
wait_ci main
if [[ $mode == --check ]]; then
    if [[ -z $target ]]; then echo "Would create $tag at $source_commit."; else wait_ci "$tag"; fi
    echo 'Check only. Nothing published.'
    exit 0
fi

if [[ $existing == false ]]; then
# --prepared reuses the publication already prepared in this checkout.
if [[ ${1:-} != --prepared ]]; then
    # Gradle starts gpg with piped stdin. Let pinentry use the invoking terminal.
    if [[ -t 0 ]]; then
        GPG_TTY=$(tty)
        export GPG_TTY
    fi
    "$root/gradlew" -p "$root" :sdk:publishReleasePublicationToReleaseStagingRepository --no-daemon --console=plain
fi
collect_assets "$staging/$coordinate"
# Copy only the new immutable coordinate; never replace older release files.
mkdir -p "$repository/$(dirname "$coordinate")"
cp -R "$staging/$coordinate" "$repository/$coordinate"
python3 - "$repository/$(dirname "$coordinate")" <<'PYMETA'
from pathlib import Path
import datetime,hashlib,sys,xml.etree.ElementTree as ET
folder=Path(sys.argv[1]);versions=sorted((p.name for p in folder.iterdir() if p.is_dir()),key=lambda v:tuple(map(int,v.split('.'))))
root=ET.Element('metadata');ET.SubElement(root,'groupId').text='ru.pushplatform';ET.SubElement(root,'artifactId').text='sdk-android'
node=ET.SubElement(root,'versioning');ET.SubElement(node,'latest').text=versions[-1];ET.SubElement(node,'release').text=versions[-1]
entries=ET.SubElement(node,'versions')
for version in versions:ET.SubElement(entries,'version').text=version
ET.SubElement(node,'lastUpdated').text=datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%d%H%M%S')
metadata=folder/'maven-metadata.xml';ET.indent(root);metadata.write_bytes(ET.tostring(root,encoding='utf-8',xml_declaration=True)+b'\n')
for algorithm in ['md5','sha1','sha256','sha512']:(folder/('maven-metadata.xml.'+algorithm)).write_text(hashlib.new(algorithm,metadata.read_bytes()).hexdigest())
PYMETA
cp "$root/LICENSE" "$repository/LICENSE"
cat > "$repository/README.md" <<EOF
# PushPilot Android public Maven repository

Repository URL: https://raw.githubusercontent.com/pushplatform/pushpilot-sdk-android/maven/

Dependency: ru.pushplatform:sdk-android:$sdk_version

Source: https://github.com/pushplatform/pushpilot-sdk-android/commit/$source_commit

Release instructions: https://github.com/pushplatform/pushpilot-sdk-android/blob/main/README.md

Artifacts under versioned paths are immutable. No authentication is needed to install.
EOF
git -C "$repository" add .
git -C "$repository" commit -m "release: publish Android SDK $sdk_version from $source_commit"
git -C "$repository" push origin maven
fi

if [[ -z $target ]]; then
    [[ -n $local_target ]] || git tag "$tag" "$source_commit"
    git push "$remote" "refs/tags/$tag"
fi
wait_ci "$tag"
refs=$(git ls-remote "$remote" "refs/tags/$tag" "refs/tags/$tag^{}")
check_tag
[[ $target == "$source_commit" ]] || fail "Cannot verify published tag $tag."

if [[ $state == missing ]]; then
    gh release create "$tag" --repo "$repo" --verify-tag --draft --title "$title" --notes-file "$work/notes"
    state=$(release_state)
fi
[[ $state != missing ]] || fail 'Release draft not visible yet. Retry this command.'
read -r -a parts <<<"$state"
for file in "${parts[@]:1}"; do
    gh release upload "$tag" "$assets/$file" --repo "$repo"
done
state=$(release_state)
if [[ $state == draft ]]; then
    gh release edit "$tag" --repo "$repo" --draft=false
elif [[ $state != published ]]; then
    fail "Incomplete release. Retry ./scripts/publish-maven.sh"
fi
[[ $(release_state) == published ]] || fail 'Check GitHub release status and retry.'
echo "Published Maven and GitHub Release — https://github.com/$repo/releases/tag/$tag"
