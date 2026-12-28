#!/usr/bin/env python3
import argparse
import io
import itertools
import json
import sys

ENTITY_ID = "e"
CLOCKS = (0, 1, 2)
VALUES = (None, False, True, {"k": "a"}, {"k": "b"})
HASH_KEYS = ("", "a", "b", "ab")
BUCKETS = ("OPEN", "WAITING", "ARCHIVE", "DISSOLVED")


class Entity:
    __slots__ = ("clock", "deleted_at", "value", "_json", "_bytes")

    def __init__(self, clock, deleted, value):
        self.clock = clock
        self.deleted_at = clock if deleted else None
        self.value = value
        self._json = None
        self._bytes = None

    @property
    def effective_clock(self):
        return max(self.clock, self.deleted_at if self.deleted_at is not None else 0)

    @property
    def deleted(self):
        return self.deleted_at is not None

    def json_text(self):
        if self._json is None:
            self._json = json.dumps(
                {
                    "id": ENTITY_ID,
                    "updated_at_ms": self.clock,
                    "deleted_at_ms": self.deleted_at,
                    "value": self.value,
                },
                sort_keys=True,
                separators=(",", ":"),
            )
        return self._json

    def json_bytes(self):
        if self._bytes is None:
            self._bytes = self.json_text().encode("utf-8")
        return self._bytes

    def __eq__(self, other):
        return isinstance(other, Entity) and self.json_text() == other.json_text()

    def __hash__(self):
        return hash(self.json_text())

    def __repr__(self):
        return self.json_text()


def winner_bytes(left, right):
    a = left.json_bytes()
    b = right.json_bytes()
    limit = min(len(a), len(b))
    for index in range(limit):
        if a[index] != b[index]:
            return a[index] - b[index]
    return len(a) - len(b)


def merge_entity(local, remote):
    if local is None:
        return remote
    if remote is None:
        return local
    if local.effective_clock > remote.effective_clock:
        return local
    if remote.effective_clock > local.effective_clock:
        return remote
    if local.deleted != remote.deleted:
        return local if local.deleted else remote
    return local if winner_bytes(local, remote) >= 0 else remote


def merge_entity_live_wins(local, remote):
    if local is None:
        return remote
    if remote is None:
        return local
    if local.effective_clock > remote.effective_clock:
        return local
    if remote.effective_clock > local.effective_clock:
        return remote
    if local.deleted != remote.deleted:
        return remote if local.deleted else local
    return local if winner_bytes(local, remote) >= 0 else remote


def merge_entity_local_wins(local, remote):
    if local is None:
        return remote
    if remote is None:
        return local
    if local.effective_clock > remote.effective_clock:
        return local
    if remote.effective_clock > local.effective_clock:
        return remote
    if local.deleted != remote.deleted:
        return local if local.deleted else remote
    return local


def merge_hashes(local, remote):
    out = {}
    for name in sorted(set(local) | set(remote)):
        left = local.get(name)
        right = remote.get(name)
        if left is None:
            out[name] = right
        elif right is None:
            out[name] = left
        elif left >= right:
            out[name] = left
        else:
            out[name] = right
    return out


def merge_hashes_drops_remote_only(local, remote):
    out = {}
    for name in sorted(local):
        left = local[name]
        right = remote.get(name)
        if right is None:
            out[name] = left
        elif left >= right:
            out[name] = left
        else:
            out[name] = right
    return out


def entities():
    return [
        Entity(clock, deleted, value)
        for clock, deleted, value in itertools.product(CLOCKS, (False, True), VALUES)
    ]


def hash_maps():
    maps = []
    for size in (0, 1, 2):
        for spec in itertools.product(HASH_KEYS, repeat=size):
            maps.append({f"k{index}": value for index, value in enumerate(spec)})
    return maps


def check_algebra(merge):
    failures = []
    sample = entities()
    for a in sample:
        if merge(a, a) != a:
            failures.append(("idempotence", (a, a), merge(a, a), a))
    for a, b in itertools.product(sample, repeat=2):
        left = merge(a, b)
        right = merge(b, a)
        if left != right:
            failures.append(("commutativity", (a, b), left, right))
    for a, b, c in itertools.product(sample, repeat=3):
        left = merge(merge(a, b), c)
        right = merge(a, merge(b, c))
        if left != right:
            failures.append(("associativity", (a, b, c), left, right))
    for a in sample:
        for b in sample:
            forward = merge(a, b)
            backward = merge(b, a)
            if forward != backward:
                failures.append(("map-commutativity", (a, b), forward, backward))
                break
    return failures


def check_delete_wins(merge):
    failures = []
    for a, b in itertools.product(entities(), repeat=2):
        if a.deleted == b.deleted or a.effective_clock != b.effective_clock:
            continue
        if not a.deleted:
            a, b = b, a
        forward = merge(a, b)
        backward = merge(b, a)
        if not forward.deleted or forward != a:
            failures.append(("delete-wins-on-equal-clock", (a, b), forward, a))
        if not backward.deleted or backward != a:
            failures.append(("delete-wins-on-equal-clock", (b, a), backward, a))
    return failures


def move_clock(entity):
    return entity.value.get("at", entity.clock)


def newest_placement(entity):
    return move_clock(entity), entity.value["ws"]


def entity_clock_placement(entity):
    return entity.clock, entity.value["ws"]


def merge_meta(local, remote, order):
    placed = max((local, remote), key=order)
    value = {"ws": placed.value["ws"]}
    if "at" in local.value or "at" in remote.value:
        value["at"] = max(move_clock(local), move_clock(remote))
    return Entity(max(local.clock, remote.clock), False, value)


def placements():
    return [
        Entity(clock, False, {"ws": ws} if at is None else {"ws": ws, "at": at})
        for clock, at, ws in itertools.product(CLOCKS, (None,) + CLOCKS, ("a", "b", "c"))
    ]


def check_placement(order):
    failures = []
    sample = placements()

    def merge(a, b):
        return merge_meta(a, b, order)

    for a in sample:
        if merge(a, a) != a:
            failures.append(("placement-idempotence", (a, a), merge(a, a), a))
    for a, b in itertools.product(sample, repeat=2):
        merged = merge(a, b)
        if merged != merge(b, a):
            failures.append(("placement-commutativity", (a, b), merged, merge(b, a)))
        newest = max((a, b), key=move_clock)
        if move_clock(a) != move_clock(b) and merged.value["ws"] != newest.value["ws"]:
            failures.append(("newest-move-wins", (a, b), merged, newest))
    for a, b, c in itertools.product(sample, repeat=3):
        left = merge(merge(a, b), c)
        right = merge(a, merge(b, c))
        if left != right:
            failures.append(("placement-associativity", (a, b, c), left, right))
    return failures


def check_hashes(merge):
    failures = []
    sample = hash_maps()
    for a in sample:
        if merge(a, a) != a:
            failures.append(("hash-idempotence", (a, a), merge(a, a), a))
    for a, b in itertools.product(sample, repeat=2):
        if merge(a, b) != merge(b, a):
            failures.append(("hash-commutativity", (a, b), merge(a, b), merge(b, a)))
    for a, b, c in itertools.product(sample, repeat=3):
        left = merge(merge(a, b), c)
        right = merge(a, merge(b, c))
        if left != right:
            failures.append(("hash-associativity", (a, b, c), left, right))
    return failures


def partition(flags):
    multibot_archived, kill_process, in_hibernated, in_archived, in_dissolved = flags
    if in_dissolved or (multibot_archived and kill_process):
        return "DISSOLVED"
    if multibot_archived or in_hibernated:
        return "ARCHIVE"
    if in_archived:
        return "WAITING"
    return "OPEN"


def in_bucket(flags, bucket):
    return partition(flags) == bucket


def in_bucket_leaky(flags, bucket):
    multibot_archived, kill_process, in_hibernated, in_archived, in_dissolved = flags
    dissolved = in_dissolved or (multibot_archived and kill_process)
    if bucket == "OPEN":
        return not dissolved and not in_archived
    if bucket == "WAITING":
        return not dissolved and not (multibot_archived or in_hibernated) and in_archived
    if bucket == "ARCHIVE":
        return not dissolved and (multibot_archived or in_hibernated)
    if bucket == "DISSOLVED":
        return dissolved
    return False


def bucket_of(flags):
    return partition(flags)


def check_buckets(in_bucket_model):
    failures = []
    states = list(itertools.product((False, True), repeat=5))
    for flags in states:
        matching = [bucket for bucket in BUCKETS if in_bucket_model(flags, bucket)]
        if len(matching) != 1:
            failures.append(("exactly-one-bucket", flags, tuple(matching), 1))
            continue
        reported = bucket_of(flags)
        if matching[0] != reported:
            failures.append(("bucket-of-agrees", flags, reported, matching[0]))
    return failures


def verify_sha256(actual_hex, expected_hex):
    if expected_hex is None:
        raise ValueError("The APK checksum does not match the release manifest")
    if actual_hex != expected_hex:
        raise ValueError("The APK checksum does not match the release manifest")


def verify_sha256_bypassed(actual_hex, expected_hex):
    return None


def verify_metadata(package_matches, version_matches_manifest, version_monotonic, signers_match):
    if not package_matches:
        raise ValueError("The APK belongs to a different app")
    if not version_matches_manifest:
        raise ValueError("The APK version does not match the manifest")
    if not version_monotonic:
        raise ValueError("The APK is not newer than this app")
    if not signers_match:
        raise ValueError("The APK signing certificate does not match the installed app")


def accepted(checks, sha_validator=verify_sha256):
    has_expected_sha256, sha256_matches, has_expected_cert, cert_matches, version_monotonic = checks
    actual = "a" * 64
    expected = actual if has_expected_sha256 and sha256_matches else ("b" * 64 if has_expected_sha256 else None)
    try:
        sha_validator(actual, expected)
        verify_metadata(
            package_matches=True,
            version_matches_manifest=True,
            version_monotonic=version_monotonic,
            signers_match=bool(has_expected_cert and cert_matches),
        )
    except ValueError:
        return False
    return True


def check_update(sha_validator=verify_sha256):
    failures = []
    required = ("has_expected_sha256", "sha256_matches", "has_expected_cert", "cert_matches", "version_monotonic")
    for checks in itertools.product((False, True), repeat=5):
        flags = dict(zip(required, checks))
        if accepted(checks, sha_validator):
            lost = [name for name in required if not flags[name]]
            if lost:
                failures.append(("acceptance-requires-security", checks, True, tuple(lost)))
    if not accepted((True, True, True, True, True), sha_validator):
        failures.append(("acceptance-reachable", (True, True, True, True, True), False, True))
    return failures


class Result:
    def __init__(self, name, states, failures):
        self.name = name
        self.states = states
        self.failures = failures


def run(merge=merge_entity, hash_merge=merge_hashes, bucket_model=in_bucket, sha_validator=verify_sha256, place=newest_placement):
    sample = entities()
    states = {
        "MultibotSyncMerge algebra": len(sample) + len(sample) ** 2 + len(sample) ** 3,
        "MultibotSyncMerge delete-wins": len(sample) ** 2,
        "MultibotSyncMerge placement": len(placements()) + len(placements()) ** 2 + len(placements()) ** 3,
        "Favicon hash semilattice": len(hash_maps()) + len(hash_maps()) ** 2 + len(hash_maps()) ** 3,
        "SessionBucketFilter partition": 2 ** 5,
        "UpdateApkVerification acceptance": 2 ** 5,
    }
    return [
        Result("MultibotSyncMerge algebra", states["MultibotSyncMerge algebra"], check_algebra(merge)),
        Result("MultibotSyncMerge delete-wins", states["MultibotSyncMerge delete-wins"], check_delete_wins(merge)),
        Result("MultibotSyncMerge placement", states["MultibotSyncMerge placement"], check_placement(place)),
        Result("Favicon hash semilattice", states["Favicon hash semilattice"], check_hashes(hash_merge)),
        Result("SessionBucketFilter partition", states["SessionBucketFilter partition"], check_buckets(bucket_model)),
        Result("UpdateApkVerification acceptance", states["UpdateApkVerification acceptance"], check_update(sha_validator)),
    ]


def describe(failure):
    name, inputs, got, expected = failure
    return f"{name}: inputs={inputs!r} got={got!r} expected={expected!r}"


def report(results, stream, label):
    states = sum(result.states for result in results)
    failures = [failure for result in results for failure in result.failures]
    if failures:
        print(f"{label} FAILED: {len(failures)} counterexample(s) over {states} states", file=stream)
        for failure in failures[:3]:
            print("  " + describe(failure), file=stream)
        return 1
    print(f"{label} OK: {states} states checked, {len(results)} invariant groups passed", file=stream)
    for result in results:
        print(f"  {result.name}: {result.states} states", file=stream)
    return 0


FAULTS = (
    ("MultibotSyncMerge delete-wins", "delete-wins flipped to live-wins on an equal clock", lambda: run(merge=merge_entity_live_wins)),
    ("MultibotSyncMerge algebra", "commutativity tie-break made local-biased", lambda: run(merge=merge_entity_local_wins)),
    ("MultibotSyncMerge placement", "newer activity allowed to revert a workspace move", lambda: run(place=entity_clock_placement)),
    ("Favicon hash semilattice", "remote-only favicon hashes dropped on merge", lambda: run(hash_merge=merge_hashes_drops_remote_only)),
    ("SessionBucketFilter partition", "archived sessions also kept in OPEN", lambda: run(bucket_model=in_bucket_leaky)),
    ("UpdateApkVerification acceptance", "SHA-256 check bypassed", lambda: run(sha_validator=verify_sha256_bypassed)),
)


def self_test():
    status = 0
    covered = set()
    for group, mutation, build in FAULTS:
        results = build()
        target = next(result for result in results if result.name == group)
        covered.add(group)
        buffer = io.StringIO()
        code = report(results, buffer, f"self-test {group}")
        if not target.failures or code != 1:
            print(f"SELF-TEST FAILED: {group} did not catch the injected fault ({mutation})", file=sys.stderr)
            status = 1
            continue
        print(f"SELF-TEST OK: {group} caught {mutation}")
        print("  " + describe(target.failures[0]))
    missing = {result.name for result in run()} - covered
    if missing:
        print(f"SELF-TEST FAILED: no injected fault for {', '.join(sorted(missing))}", file=sys.stderr)
        status = 1
    if report(run(), sys.stdout, "self-test clean model") != 0:
        print("SELF-TEST FAILED: the unmodified model does not pass its own invariants", file=sys.stderr)
        status = 1
    return status


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Exhaustively model-check the Multibot sync, inbox bucket and APK update invariants.",
    )
    parser.add_argument("--self-test", action="store_true", help="Inject one fault per invariant and require every one to be caught.")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()
    return report(run(), sys.stdout, "invariants")


if __name__ == "__main__":
    sys.exit(main())
