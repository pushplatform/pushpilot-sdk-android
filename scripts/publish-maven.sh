#!/usr/bin/env bash
# ./scripts/publish-maven.sh [--check | --prepared]
set -euo pipefail

fail() { printf '%s\n' "$*" >&2; exit 1; }
mode=${1:-}
[[ $# -le 1 ]] || fail 'Use --check or --prepared.'
case "$mode" in ''|--prepared|--check) ;; *) fail "Unknown option: $mode" ;; esac

signing_key=A71B2CC8B220144377C9EB2685084BEFE83D9955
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
    echo "GitHub Maven $sdk_version already published from $source_commit. Reusing the original artifacts."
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

github_auth=false
api() {
    if [[ $mode == --check || $github_auth == false ]]; then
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

# Central accepts the same signed files that GitHub Maven publishes. Never rebuild on retry.
central() {
    python3 - "$1" "$sdk_version" "$coordinate" "$assets" "$work" <<'PY'
import base64, fcntl, getpass, json, re, subprocess, sys, time
from pathlib import Path

mode, version, coordinate, assets, work = sys.argv[1:]
work, assets = Path(work), Path(assets)
name = f'sdk-android-{version}'
api = 'https://central.sonatype.com/api/v1/publisher'
url = f'https://repo.maven.apache.org/maven2/{coordinate}/{name}.aar'
state = Path(subprocess.check_output(['git', 'rev-parse', '--git-common-dir'], text=True).strip()) / f'central-{version}.id'

def public():
    path = work / 'central.aar'
    code = subprocess.check_output(['curl', '-sS', '--max-time', '45', '--retry', '2',
                                    '-o', str(path), '-w', '%{http_code}', url], text=True)
    if code == '404':
        return False
    if code != '200':
        raise SystemExit(f'Central HTTP {code}. Cannot determine publication state.')
    aar = assets / (name + '.aar')
    if not aar.is_file() or path.read_bytes() != aar.read_bytes():
        raise SystemExit('Central already contains this version. Cannot verify identical GitHub Maven AAR.')
    print('Maven Central verified — ' + url, flush=True)
    return True

portal = 'https://central.sonatype.com/publishing/deployments'

def valid_id(value):
    return re.fullmatch(r'[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}', value)

def save_state(value):
    tmp = state.with_suffix('.tmp')
    tmp.write_text(value + '\n')
    tmp.replace(state)

def prompt(label):
    with open('/dev/tty', 'r') as tty:
        print(label, end='', flush=True, file=sys.stderr)
        return tty.readline().strip()

if public():
    sys.exit(0)
if mode == '--check':
    saved = state.read_text().strip() if state.exists() else ''
    if valid_id(saved):
        print('Maven Central — deployment ' + saved)
    elif state.exists():
        print(f'Статус загрузки неизвестен. Проверьте {portal} и повторите ./scripts/publish-maven.sh')
    else:
        print('Maven Central — not published')
    sys.exit(0)

lock = state.with_suffix('.lock').open('a')
try:
    fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
except BlockingIOError:
    raise SystemExit('Another Central upload is already running for this version.')

deployment = state.read_text().strip() if state.exists() else ''
recovering = state.exists() and not valid_id(deployment)
if recovering:
    print(f'Прошлая отправка {name} не вернула ID. Проверьте {portal}', flush=True)
    choice = prompt('Введите ID существующей загрузки или RETRY, если загрузки нет. Enter — отмена: ')
    if choice == 'RETRY':
        deployment = ''
    elif valid_id(choice):
        deployment = choice
    else:
        raise SystemExit('Отменено. Пакет не отправлен.')

def token():
    user = prompt('Central token username: ')
    password = getpass.getpass('Central token password: ')
    if not user or not password:
        raise SystemExit('Введите оба поля токена Sonatype Central.')
    return b'Authorization: Bearer ' + base64.b64encode(f'{user}:{password}'.encode()) + b'\n'

# Pass the token on stdin. Neither curl arguments nor the state file contain credentials.
header = None
def request(endpoint, *options, upload=False):
    global header
    for _ in range(3):
        if header is None:
            header = token()
        if upload:
            if public():
                sys.exit(0)
            save_state('uploading')
        try:
            response = subprocess.check_output([
                'curl', '--disable', '--silent', '--show-error', '--max-time', '120',
                '--header', '@-', '--write-out', '\\n%{http_code}', *options, api + endpoint
            ], input=header).decode()
        except (subprocess.CalledProcessError, UnicodeError):
            raise SystemExit(f'Нет ответа от Central. Проверьте {portal} и повторите команду.')
        body, _, code = response.rpartition('\n')
        if code in ('401', '403'):
            if upload:
                state.unlink(missing_ok=True)
            print(f'Central HTTP {code}. Проверьте токен и права на публикацию. Введите данные заново.',
                  file=sys.stderr)
            header = None
            continue
        if not code.startswith('2'):
            if upload and code in ('400', '413', '415', '422', '429'):
                state.unlink(missing_ok=True)
            raise SystemExit(f'Central HTTP {code}. Проверьте {portal} и повторите команду.')
        return body.strip()
    raise SystemExit('Central отклонил авторизацию. Проверьте токен на https://central.sonatype.com/usertoken')

if not deployment:
    deployment = request(f'/upload?publishingType=AUTOMATIC&name={name}', '--form',
                         f'bundle=@{work / "central.zip"}', upload=True)
    if not valid_id(deployment):
        raise SystemExit(f'Central не вернул ID. Проверьте {portal} и повторите команду.')
    save_state(deployment)
    recovering = False

print(f'Central deployment {deployment}', flush=True)
last = None
for attempt in range(60):
    if attempt:
        time.sleep(15)
    try:
        result = json.loads(request('/status?id=' + deployment, '--request', 'POST'))
        status = result['deploymentState']
    except (ValueError, KeyError, TypeError):
        raise SystemExit('Не удалось получить статус Central. Повторите ./scripts/publish-maven.sh')
    if recovering:
        expected = f'pkg:maven/ru.pushplatform/sdk-android@{version}'
        if result.get('deploymentId') != deployment or not (
                expected in (result.get('purls') or []) or result.get('deploymentName') == name):
            raise SystemExit('Не удалось подтвердить, что ID относится к этой версии. Проверьте Central Portal.')
        save_state(deployment)
        recovering = False
    if status != last:
        print('Maven Central — ' + status, flush=True)
        last = status
    if status == 'FAILED':
        state.unlink()
        raise SystemExit('Central validation failed: ' + json.dumps(result.get('errors', {}), ensure_ascii=False))
    if status == 'PUBLISHED':
        if not public():
            print('Sonatype accepted the publication. The public AAR is still propagating. Do not upload again.')
        sys.exit(0)
    if status not in ('PENDING','VALIDATING','VALIDATED','PUBLISHING'):
        raise SystemExit('Unexpected Central status. Check Central Portal.')
raise SystemExit('Central is still processing. Repeat ./scripts/publish-maven.sh to resume status checks.')
PY
}

prepare_bundle() {
    python3 - "$1" "$coordinate" "$assets" "$work" "$signing_key" <<'PY'
import hashlib, subprocess, sys, zipfile
from pathlib import Path
folder, coordinate, assets, work, key = sys.argv[1:]
folder = Path(folder)
with zipfile.ZipFile(Path(work) / 'central.zip', 'w', compression=zipfile.ZIP_DEFLATED) as bundle:
    for asset in sorted(Path(assets).glob('sdk-*')):
        sig = folder / (asset.name + '.asc')
        if not sig.is_file() or sig.is_symlink():
            raise SystemExit(f'Missing signature {sig.name}')
        check = subprocess.run(['gpg', '--batch', '--no-auto-key-retrieve', '--status-fd=1', '--verify',
                                str(sig), str(asset)], text=True, capture_output=True)
        if check.returncode or not any(key in line.split() for line in check.stdout.splitlines()
                                       if line.startswith('[GNUPG:] VALIDSIG ')):
            raise SystemExit(f'Invalid signature or missing public signing key for {asset.name}')
        path = coordinate + '/' + asset.name
        data = asset.read_bytes()
        bundle.writestr(path, data)
        bundle.writestr(path + '.asc', sig.read_bytes())
        for algo in ('md5','sha1','sha256','sha512'):
            bundle.writestr(path + '.' + algo, hashlib.new(algo, data).hexdigest())
print('Verified original signatures and prepared the Maven Central bundle.')
PY
}

if [[ $existing == true ]]; then collect_assets "$repository/$coordinate"; fi
title="v$sdk_version"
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
if [[ $mode != --check && $state != published ]]; then
    command -v gh >/dev/null || fail 'Install GitHub CLI with brew install gh.'
    if ! gh auth status --hostname github.com >/dev/null 2>&1; then
        gh auth login --hostname github.com --web --git-protocol https
    fi
    [[ $(gh api "repos/$repo" --jq '.permissions.push') == true ]] || fail "GitHub write access required for $repo."
    github_auth=true
    state=$(release_state)
fi
echo "GitHub Release $tag — $state"
if [[ $state != missing ]]; then
    [[ $existing == true && -n $target ]] || fail 'Existing GitHub release lacks Maven artifacts or tag.'
fi
if [[ $existing == true ]]; then
    prepare_bundle "$repository/$coordinate"
fi
if [[ $state == published ]]; then
    echo "https://github.com/$repo/releases/tag/$tag"
    central "$mode"
    exit 0
fi
wait_ci main
if [[ $mode == --check ]]; then
    if [[ -z $target ]]; then echo "Would create $tag at $source_commit."; else wait_ci "$tag"; fi
    central "$mode"
    echo 'Check only. Nothing published.'
    exit 0
fi

publish_github_maven() {
# --prepared reuses the publication already prepared in this checkout.
if [[ $mode != --prepared ]]; then
    # Gradle starts gpg with piped stdin. Let pinentry use the invoking terminal.
    if [[ -t 0 ]]; then
        GPG_TTY=$(tty)
        export GPG_TTY
    fi
    "$root/gradlew" -p "$root" :sdk:publishReleasePublicationToReleaseStagingRepository \
        :sdk-android-rustore:publishReleasePublicationToReleaseStagingRepository \
        :sdk-android-huawei:publishReleasePublicationToReleaseStagingRepository \
        -Psigning.gnupg.keyName="$signing_key" --no-daemon --console=plain
fi
collect_assets "$staging/$coordinate"
prepare_bundle "$staging/$coordinate"
# Copy only the new immutable coordinate; never replace older release files.
mkdir -p "$repository/$(dirname "$coordinate")"
cp -R "$staging/$coordinate" "$repository/$coordinate"
# The optional Android transports are distributed on the GitHub Maven branch.
# Stage both with the core in a single commit. Central still receives only the core.
for artifact in sdk-android-rustore sdk-android-huawei; do
    path="ru/pushplatform/$artifact/$sdk_version"
    [[ ! -e "$repository/$path" ]] || fail "Refusing to overwrite $path"
    for suffix in aar pom; do
        [[ -s "$staging/$path/$artifact-$sdk_version.$suffix" ]] || fail "Missing $artifact $suffix"
    done
    mkdir -p "$repository/$(dirname "$path")"
    cp -R "$staging/$path" "$repository/$path"
done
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
}

if [[ $existing == false ]]; then publish_github_maven; fi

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
central "$mode"
