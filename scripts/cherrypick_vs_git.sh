#!/bin/bash
# Checks DELTA's cherry-pick predictions against real git on a public GitHub repository.
#
#   scripts/cherrypick_vs_git.sh owner/repo target_branch source_branch [max_commits] [work_dir]
#
# Needs git, python3 and the gh CLI (signed in). For each non-merge commit the source has and the target lacks:
#   1. git cherry-picks it alone onto the target and compares the conflicting files with DELTA's prediction;
#   2. replays DELTA's plan (the required commits, then the pick) with git and checks that git agrees with the verdict.
# Conflicts in the replay are resolved the way DELTA's simulator resolves them (the target's side wins), so later picks
# in a plan see the same files.
set -euo pipefail

REPO=$1; TARGET=$2; SOURCE=$3; MAX=${4:-50}
WORK=${5:-$(mktemp -d)}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
W="$WORK/$(echo "$REPO" | tr '/' '_')"
mkdir -p "$W"
: "${JAVA_HOME:=/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export JAVA_HOME

[ -d "$W/repo" ] || git clone -q "https://github.com/$REPO.git" "$W/repo"
git -C "$W/repo" fetch -q origin "$TARGET" "$SOURCE"
# No paging parameters: with them GitHub lists the oldest commits first, without them the newest 250.
gh api "repos/$REPO/compare/$TARGET...$SOURCE" \
  --jq '.commits[] | "\(.sha)|\(.parents|map(.sha)|join(","))|\(.commit.author.name)|\(.commit.author.date[0:10])|\(.commit.message|split("\n")[0])"' \
  | tail -"$MAX" > "$W/commits.txt"

(cd "$ROOT" && DELTA_GIT_REPO="$W/repo" DELTA_COMMITS="$W/commits.txt" DELTA_TARGET="origin/$TARGET" DELTA_OUT="$W/pred.txt" \
  ./gradlew -q :app:testDebugUnitTest --tests 'com.changescope.CherryPickGitCheck' --rerun-tasks)

cd "$W/repo"
G="git -c user.name=check -c user.email=check@localhost -c core.editor=true"
# A pick that fails without a conflict was refused by git, not tested. Counting it as clean would hide it.
refused() { echo "git refused to pick $1: $(tail -1 "$W/git.err")" >&2; exit 1; }
reset() { git cherry-pick --abort >/dev/null 2>&1 || true; git reset -q --hard "origin/$TARGET"; git clean -qfd; }

# 1. Each commit alone.
: > "$W/git.txt"
while IFS='|' read -r sha _; do
  reset
  ok=1; $G cherry-pick --no-commit "$sha" >/dev/null 2>"$W/git.err" || ok=0
  u=$(git diff --name-only --diff-filter=U | sort | paste -sd, -)
  [ "$ok" = 1 ] || [ -n "$u" ] || refused "$sha"
  echo "$sha|$u" >> "$W/git.txt"
done < "$W/pred.txt"

# 2. Each plan, in order.
: > "$W/replay.txt"
while IFS='|' read -r sha verdict plan _predicted _missing; do
  reset; conf=""
  for e in ${plan//,/ }; do
    s=${e%:m}; m=""; [ "$e" != "$s" ] && m="-m 1"
    if ! $G cherry-pick $m --keep-redundant-commits --allow-empty "$s" >/dev/null 2>"$W/git.err"; then
      u=$(git diff --name-only --diff-filter=U | sort | paste -sd, -)
      [ -n "$u" ] || refused "$s"
      git cherry-pick --abort >/dev/null 2>&1 || true; git reset -q --hard; git clean -qfd
      [ -n "$u" ] && conf="$conf${conf:+,}$u"
      if ! $G cherry-pick $m -X ours --keep-redundant-commits --allow-empty "$s" >/dev/null 2>&1; then
        for f in $(git diff --name-only --diff-filter=U); do
          if git checkout --ours -- "$f" 2>/dev/null; then git add -- "$f"; else git update-index --force-remove -- "$f"; rm -f -- "$f"; fi
        done
        $G cherry-pick --continue >/dev/null 2>&1 || git cherry-pick --skip >/dev/null 2>&1 || true
      fi
    fi
  done
  echo "$sha|$verdict|$conf" >> "$W/replay.txt"
done < "$W/pred.txt.plans"
reset

python3 - "$W" <<'PY'
import re, sys
W = sys.argv[1]
# Same rule as Docs.isDoc in BranchHistory.kt.
DOC = re.compile(r'(\.(md|rst|adoc|asciidoc)$)|(^|/)(CHANGES|CHANGELOG|HISTORY|NEWS|AUTHORS|RELEASE)[^/]*$|^docs/', re.I)
def files(s): return set(filter(None, s.split(',')))
pred = {l.split('|')[0]: files(l.rstrip('\n').split('|')[1]) for l in open(W + '/pred.txt')}
git = {l.split('|')[0]: files(l.rstrip('\n').split('|')[1]) for l in open(W + '/git.txt')}
tp = sum(len(pred[s] & git[s]) for s in pred); fp = sum(len(pred[s] - git[s]) for s in pred); fn = sum(len(git[s] - pred[s]) for s in pred)
print(f"Single picks: {len(pred)} commits, {sum(bool(g) for g in git.values())} conflict in git, "
      f"{sum(bool(pred[s]) == bool(git[s]) for s in pred)} with the same conflict/clean answer; "
      f"conflicting files TP {tp} FP {fp} FN {fn}")
ok = {}
for l in open(W + '/replay.txt'):
    sha, verdict, conf = l.rstrip('\n').split('|')
    g = files(conf); code = {f for f in g if not DOC.search(f)}
    agrees = {'SAFE': not g, 'SAFE_WITH_WARNINGS': not g, 'NEEDS_COMMITS': not g, 'DOCS_CONFLICT': bool(g) and not code,
              'CONFLICT': bool(g), 'BLOCKED': True}[verdict]
    n, a = ok.get(verdict, (0, 0)); ok[verdict] = (n + 1, a + agrees)
    if not agrees: print(f"  git disagrees with {verdict} for {sha[:7]}: conflicts {sorted(g)}")
print("Plans replayed with git (verdict: plans, git agrees):", ", ".join(f"{v} {n}/{a}" for v, (n, a) in sorted(ok.items())))
print("BLOCKED is not checked by git: git applies text, it does not resolve symbols.")
PY
cat "$W/pred.txt.timing"
