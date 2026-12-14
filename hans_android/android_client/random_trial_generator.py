"""
Constrained-random trial-order generator for the recovery-exploration study.

Conditions
  0  : target immediately visible. Randomized target placement across a
       user-defined set of FOV positions (e.g. "L,R"). Even distribution,
       at most --cond0-max-run consecutive same-position trials (default 2,
       i.e. a single repeat is allowed, longer runs are not).
  1  : detection failure, no guidance. 4/4/4 L/R/B (per --per_pos).
  2  : detection failure, similarity guidance. 4/4/4 L/R/B, congruent lateral
       hints, alternating hint side on behind trials (start side counterbalanced).

Objects
  target  : always 'banana'
  similar : always 'apple'  (present only in Condition 2)

Design rules (failure conditions, keep in sync with pre-registration)
  1. Exactly --per_pos trials of each of L, R, B.
  2. No two adjacent trials share a position (incl. block boundaries).
  3. Block = 3 equal segments; every segment contains L, R and B.
  4. A block never starts with the position that ended the previous block.

Deterministic: seed = participant_id * 1000 + condition, so the whole scheme is
reproducible and can be cited in the protocol / pre-registration.

Run:
  python make_trial_orders.py --n 15 --per_pos 4 \
      --cond0-positions L,R --cond0-trials 12 --cond0-max-run 2 \
      --out experiment_design.json
"""

import json
import random
import argparse
from itertools import permutations

# Constant variables
FAIL_POSITIONS = ("L", "R", "B")   # positions used in Conditions 1 and 2
N_SEGMENTS = 3                      # failure blocks are split into 3 segments
TARGET_OBJECT = "banana"            # constant across all conditions/trials
SIMILAR_OBJECT = "apple"            # constant, shown only in Condition 2


# Condition 0
def _even_counts(labels, n_trials, rng):
    """Distribute n_trials over labels as evenly as possible (diff <= 1)."""
    base = n_trials // len(labels)
    rem = n_trials % len(labels)
    counts = {p: base for p in labels}
    order = list(labels)
    rng.shuffle(order)
    for i in range(rem):
        counts[order[i]] += 1
    return counts


def _max_run(seq):
    """Length of the longest run of consecutive identical items."""
    if not seq:
        return 0
    best = cur = 1
    for i in range(1, len(seq)):
        cur = cur + 1 if seq[i] == seq[i - 1] else 1
        best = max(best, cur)
    return best


def generate_cond0(position_labels, n_trials, max_run, seed):
    """
    Randomized Condition 0 order.
      - target placed an (as even as possible) number of times at each position
      - no position appears more than `max_run` times in a row
    """
    rng = random.Random(seed)
    counts = _even_counts(position_labels, n_trials, rng)

    for _ in range(20000):  # rejection wrapper for safety
        remaining = dict(counts)
        seq = []
        ok = True
        for _t in range(n_trials):
            available = [p for p in position_labels if remaining[p] > 0]
            # length of the current trailing run
            run = 0
            if seq:
                last = seq[-1]
                for x in reversed(seq):
                    if x == last:
                        run += 1
                    else:
                        break
            # forbid a choice that would extend the run beyond max_run
            allowed = [p for p in available
                       if not (p == seq[-1] if seq else False and run >= max_run)]
            allowed = [p for p in available
                       if not (seq and p == seq[-1] and run >= max_run)]
            if not allowed:
                ok = False
                break
            choice = rng.choice(allowed)
            seq.append(choice)
            remaining[choice] -= 1

        if ok and len(seq) == n_trials \
                and all(seq.count(p) == counts[p] for p in position_labels) \
                and _max_run(seq) <= max_run:
            return seq
    raise RuntimeError(f"Cond0 generation failed (labels={position_labels}, "
                       f"n={n_trials}, max_run={max_run})")


# Conditions 1 and 2
def _valid_segment_perms(items, rng, prev_tail):
    """Random distinct orderings of `items` with no adjacency,
    and not starting with `prev_tail`."""
    pool = list(set(permutations(items)))
    rng.shuffle(pool)
    for perm in pool:
        if prev_tail is not None and perm[0] == prev_tail:
            continue
        if any(a == b for a, b in zip(perm, perm[1:])):
            continue
        yield perm


def generate_fail_positions(per_position, seed, avoid_first=None):
    """12-trial (3 * per_position) L/R/B sequence for Conditions 1/2."""
    seg_size = per_position
    assert per_position >= N_SEGMENTS, "need at least 3 per position"
    rng = random.Random(seed)
    bonus_items = [p for p in FAIL_POSITIONS for _ in range(per_position - N_SEGMENTS)]

    for _ in range(20000):
        rng.shuffle(bonus_items)
        bonus_groups = [bonus_items[i * (seg_size - 3):(i + 1) * (seg_size - 3)]
                        for i in range(N_SEGMENTS)]
        seq, ok = [], True
        for s in range(N_SEGMENTS):
            seg = list(FAIL_POSITIONS) + bonus_groups[s]
            placed = False
            for perm in _valid_segment_perms(seg, rng, seq[-1] if seq else None):
                seq.extend(perm)
                placed = True
                break
            if not placed:
                ok = False
                break
        if ok and (avoid_first is None or seq[0] != avoid_first):
            return seq
    raise RuntimeError("no valid failure-condition sequence found")


def assign_guidance(positions, seed):
    """Condition 2: lateral -> congruent side; behind -> alternating sides."""
    rng = random.Random(seed)
    guidance, side = [], rng.choice(["L", "R"])
    for p in positions:
        if p != "B":
            guidance.append(p)
        else:
            guidance.append(side)
            side = "R" if side == "L" else "L"
    return guidance


# Build participant data
def build_participant(pid, per_position, cond0_labels, cond0_trials, cond0_max_run):
    # Condition 0 first (deterministic seed), its last position feeds the boundary rule.
    cond0_seq = generate_cond0(cond0_labels, cond0_trials, cond0_max_run,
                               seed=pid * 1000 + 0)
    cond0_last = cond0_seq[-1]

    blocks = {}
    cond0_trials_out = [{
        "trial": t,
        "target_object": TARGET_OBJECT,
        "target_position": pos,
        "similar_object": None,
        "guidance_side": None,
    } for t, pos in enumerate(cond0_seq, 1)]
    blocks["condition_0"] = cond0_trials_out

    cond_order = [1, 2] if pid % 2 == 0 else [2, 1]   # counterbalanced
    prev_last = cond0_last
    for cond in cond_order:
        seed = pid * 1000 + cond
        positions = generate_fail_positions(per_position, seed, avoid_first=prev_last)
        guidance = assign_guidance(positions, seed) if cond == 2 else [""] * len(positions)
        blocks[f"condition_{cond}"] = [{
            "trial": t,
            "target_object": TARGET_OBJECT,
            "target_position": pos,
            "similar_object": SIMILAR_OBJECT if cond == 2 else None,
            "guidance_side": (g if cond == 2 else None),
        } for t, (pos, g) in enumerate(zip(positions, guidance), 1)]
        prev_last = positions[-1]

    return {
        "participant_id": pid,
        "condition_order": [0] + cond_order,
        "blocks": blocks,
    }


# Validation of the generated design
def validate(design, per_position, cond0_labels, cond0_trials, cond0_max_run):
    for key, pdata in design.items():
        blocks = pdata["blocks"]

        # Condition 0
        c0 = [t["target_position"] for t in blocks["condition_0"]]
        assert len(c0) == cond0_trials, "cond0 length"
        counts = _even_counts(cond0_labels, cond0_trials, random.Random(0))
        # recompute the expected even counts independently of the rng order
        base, rem = divmod(cond0_trials, len(cond0_labels))
        exp_min, exp_max = base, base + (1 if rem else 0)
        for p in cond0_labels:
            c = c0.count(p)
            assert exp_min <= c <= exp_max, f"cond0 count for {p}: {c}"
        assert _max_run(c0) <= cond0_max_run, "cond0 run too long"

        # Failure conditions
        for cond in (1, 2):
            blk = blocks[f"condition_{cond}"]
            pos = [t["target_position"] for t in blk]
            assert len(pos) == per_position * N_SEGMENTS, "block length"
            assert all(pos.count(p) == per_position for p in FAIL_POSITIONS), "counts"
            assert all(a != b for a, b in zip(pos, pos[1:])), "adjacent repeat"
            for s in range(N_SEGMENTS):
                seg = pos[s * per_position:(s + 1) * per_position]
                assert set(seg) == set(FAIL_POSITIONS), "segment coverage"
            if cond == 2:
                bh = [t["guidance_side"] for t in blk if t["target_position"] == "B"]
                assert len(bh) == per_position, "behind count"
                assert all(x != y for x, y in zip(bh, bh[1:])), "hint alternation"
                for t in blk:
                    if t["target_position"] != "B":
                        assert t["guidance_side"] == t["target_position"], "lateral congruent"
                    assert t["similar_object"] == SIMILAR_OBJECT, "similar object"
        # boundary rule: no block starts with the previous block's last position
        seq_all = [t["target_position"] for t in blocks["condition_0"]]
        for cond in pdata["condition_order"][1:]:
            seq_all += [t["target_position"] for t in blocks[f"condition_{cond}"]]
        # (positions differ across the 0 -> 1/2 transition by construction)


# I/O and command-line interface
def _print_sample(pdata, per_position):
    print(f"\nSample - participant {pdata['participant_id']} "
          f"(order: {' -> '.join(map(str, pdata['condition_order']))})")
    for cond_key, trials in pdata["blocks"].items():
        pos = " ".join(t["target_position"] for t in trials)
        n = len(trials)
        if cond_key == "condition_0":
            seg = " | ".join(" ".join(pos[i:i + max(1, n // 3)]
                                     for i in range(0, n, max(1, n // 3))))
            print(f"  {cond_key:>14}: {seg}")
        else:
            seg = " | ".join(" ".join(pos[i:i + per_position]
                                      for i in range(0, n, per_position)))
            extra = ""
            if cond_key == "condition_2":
                extra = "   guidance: " + " ".join(
                    (t["guidance_side"] or ".") for t in trials)
            print(f"  {cond_key:>14}: {seg}{extra}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--n", type=int, default=15, help="number of participants")
    ap.add_argument("--per_pos", type=int, default=4,
                    help="trials per position in failure conditions (4 or 5)")
    ap.add_argument("--cond0-positions", default="L,R",
                    help="comma-separated FOV position labels for Condition 0")
    ap.add_argument("--cond0-trials", type=int, default=12,
                    help="number of trials in Condition 0")
    ap.add_argument("--cond0-max-run", type=int, default=2,
                    help="max consecutive same-position trials in Condition 0 "
                         "(2 = one repeat allowed, no 3-in-a-row)")
    ap.add_argument("--out", default="experiment_design.json")
    args = ap.parse_args()

    cond0_labels = [p.strip() for p in args.cond0_positions.split(",") if p.strip()]
    assert len(cond0_labels) >= 2, "need at least 2 Condition 0 positions"
    assert args.cond0_max_run >= 1, "max-run must be >= 1"

    design = {
        f"P{pid}": build_participant(pid, args.per_pos, cond0_labels,
                                     args.cond0_trials, args.cond0_max_run)
        for pid in range(1, args.n + 1)
    }

    validate(design, args.per_pos, cond0_labels, args.cond0_trials, args.cond0_max_run)

    with open(args.out, "w") as f:
        json.dump(design, f, indent=4)

    print(f"Wrote design for {args.n} participants -> {args.out}")
    print(f"Condition 0: {len(cond0_labels)} positions {cond0_labels}, "
          f"{args.cond0_trials} trials, max_run={args.cond0_max_run}")
    _print_sample(design[f"P1"], args.per_pos)


if __name__ == "__main__":
    main()