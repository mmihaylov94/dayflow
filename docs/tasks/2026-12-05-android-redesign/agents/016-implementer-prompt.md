Addendum to D015, same repair round 2 and same file: apply reviewer D014 finding 1 (decision R2-1 in `decisions.md`).

- Scale the short-mode threshold by `fontScale.coerceAtLeast(1f)`, so 200% text switches to short mode at about 440 dp.
- Check that this does not put portrait phones with the keyboard into short mode at 200%: Pixel 8 portrait with the keyboard has roughly 580 dp available. Report the result.
- The reviewer's notes are in `agents/014-reviewer-result.md` finding 1.

Report D015 and this addendum together, once.
