MLS groups this device was creating when a team migration was interrupted no longer stay waiting for a Welcome that never comes. The next migration check asks for them to be joined once sync is live. Each pending group is then joined in its own CoreCrypto transaction, marked established when CoreCrypto already has it at the current epoch, and dropped when the backend reports it as not found or access denied.

  - Migration: none for consumers.
