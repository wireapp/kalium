Asset download and SFT logs no longer print the `WWW-Authenticate` header value or the SFT request body. The asset log says whether the header was present, and the SFT log gives the request size in bytes.

  - ABI: no change
  - Source: no change
  - Behavior: the asset log line changes from `ASSETS 401: "WWWAuthenticate header": "<value>"` to `ASSETS 401: WWW-Authenticate header present=true`. It now appears on a real HTTP 401, and no longer on another 4xx whose body says `code: 401`. The SFT log line changes from `with data: <body>` to `with data size=<n> bytes`.
