# Reference image review

Uploaded and imported images are not evidence of authenticity by themselves.
New reference images default to `UNVERIFIED`; dataset imports are marked
`PENDING_REVIEW`. Spring only exposes `VERIFIED` images through
`GET /api/ml/reference-images`, so unreviewed content is not used for CLIP
matching.

The authenticated review gallery is available at
`/admin/reference-images.html`. Configure both `VERIFYX_REVIEW_USERNAME` and
`VERIFYX_REVIEW_PASSWORD` in the backend process environment to provision its
single reviewer account. The reviewer can approve or reject images individually;
review decisions are recorded with `reviewed_at` and `reviewed_by`. Approval
also records `verified_at` and `verified_by`.

The review API and gallery require HTTP Basic authentication and retain CSRF
protection for state-changing requests. If either credential is missing, no
reviewer account is provisioned. Do not expose the review credentials in source
control or logs. HTTP Basic is suitable only for local development over HTTP;
use HTTPS before exposing the review interface on any shared network.

Replacing an image resets its status and review metadata, because the new bytes
have not been reviewed. Only `VERIFIED` records enter the ML reference inventory
or can be read through the ML image-content endpoint. Approval qualifies an
image as a reference for visual matching; it is not evidence that a scanned
product is authentic.
