# Model registry and prediction provenance

## Registry contract

Each model is identified by the immutable pair `(modelId, modelVersion)` and is scoped to one sport and market. A version is registered as `candidate`; duplicate identities cannot overwrite an existing version. The registry records the training cutoff, out-of-sample window, sample count, Brier score, ECE, the 95% lower confidence bound of net yield, the validation report JSON itself, and a SHA-256 digest verified against its exact stored bytes.

Promotion is explicit and never performed by the learner. The default approval policy requires:
- At least 500 out-of-sample observations.
- An out-of-sample period of at least 30 days, beginning strictly after the model training cutoff.
- Brier score no greater than 0.24 and ECE no greater than 0.05.
- A strictly positive 95% lower confidence bound for net yield after costs.
- A valid validation-report digest.

These are initial conservative engineering defaults, not proof of profitability. Thresholds must be assessed by sport/market and calibrated against representative historical data before production use. A model can be revoked; revoked versions cannot authorize predictions through the Android gateway.

## Prediction provenance

Every persisted prediction is tied to:
- Exact model ID and immutable version.
- A separately persisted feature snapshot containing the feature payload, source IDs, event/sport/market scope and as-of/capture timestamps. The SHA-256 digest is computed from length-prefixed provenance and payload fields; the prediction has a foreign key to that snapshot.
- Canonical sport/market family for model scope, plus the exact provider-specific market ID, event, selection and bookmaker. Provider market IDs are event-scoped and must not be used as reusable model-market identities.
- Probability, standard error and uncertainty multiplier.
- A SHA-256 digest of the feature/data snapshot.
- Prediction timestamp and exact quote key.

A prediction is accepted only when the model is approved, its approval predates the prediction, its training cutoff predates the prediction, and its sport/market match. The Room transaction rechecks the model state, quote identity and feature-snapshot scope before insertion. Duplicate feature snapshots are idempotent only when the stored record exactly matches the hash-keyed record. The FFI gateway loads predictions from this registry; callers no longer provide a free-form probability or an eligibility boolean.

## Migration and failure behavior

Room database migration v1→v2 adds `model_registry` and `predictions` without dropping existing quote data. If a model is revoked, missing, out of scope, or approved after prediction time, evaluation fails closed. Missing feature provenance or an invalid timestamp also rejects persistence.

## Explicit non-goals

This block does not train predictive models, prove that a model is profitable, fetch external sports features, create PAPER bets, reserve portfolio exposure, settle outcomes, or enable LIVE. It establishes governed model identity and auditable prediction provenance so those later components have trustworthy inputs.
