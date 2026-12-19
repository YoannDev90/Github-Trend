use std::io::Write;
use std::path::Path;

use aes_gcm::aead::{Aead, OsRng};
use aes_gcm::{AeadCore, Aes256Gcm, Key, KeyInit, Nonce};

use crate::error::CoreError;

const KEY_FILE_NAME: &str = "github-token.key";
const KEY_LEN: usize = 32;
const NONCE_LEN: usize = 12;

/// Encrypts the GitHub token at rest.
///
/// The key lives next to the database with owner-only permissions. There is no
/// OS keyring: Flatpak and Android builds make a real keyring a per-platform
/// problem, and a key file still keeps the token out of plain text in the
/// database.
pub struct Vault {
    key: Key<Aes256Gcm>,
}

impl Vault {
    pub fn open(data_dir: &Path) -> Result<Self, CoreError> {
        let path = data_dir.join(KEY_FILE_NAME);
        let bytes = load_or_create_key(&path)?;
        Ok(Self {
            key: *Key::<Aes256Gcm>::from_slice(&bytes),
        })
    }

    /// Returns `nonce || ciphertext` as hex, which is what goes in the column.
    pub fn seal(&self, plaintext: &str) -> Result<String, CoreError> {
        let cipher = Aes256Gcm::new(&self.key);
        let nonce = Aes256Gcm::generate_nonce(&mut OsRng);
        let ciphertext = cipher
            .encrypt(&nonce, plaintext.as_bytes())
            .map_err(|_| CoreError::Crypto {
                detail: "encryption failed".to_string(),
            })?;

        let mut payload = nonce.to_vec();
        payload.extend(ciphertext);
        Ok(to_hex(&payload))
    }

    pub fn reveal(&self, stored: &str) -> Result<String, CoreError> {
        let bytes = from_hex(stored).ok_or_else(|| CoreError::Crypto {
            detail: "stored token is not hex".to_string(),
        })?;
        if bytes.len() <= NONCE_LEN {
            return Err(CoreError::Crypto {
                detail: "stored token is too short".to_string(),
            });
        }

        let (nonce, ciphertext) = bytes.split_at(NONCE_LEN);
        let cipher = Aes256Gcm::new(&self.key);
        let plaintext = cipher
            .decrypt(Nonce::from_slice(nonce), ciphertext)
            .map_err(|_| CoreError::Crypto {
                detail: "cannot decrypt the token, the key file changed".to_string(),
            })?;

        String::from_utf8(plaintext).map_err(|err| CoreError::Crypto {
            detail: err.to_string(),
        })
    }
}

/// Reads the key, replacing a file that cannot be a key instead of refusing to
/// start: a lost or corrupted key means the stored token is gone, not the app.
fn load_or_create_key(path: &Path) -> Result<Vec<u8>, CoreError> {
    if path.exists() {
        let bytes = std::fs::read(path)?;
        if bytes.len() == KEY_LEN {
            tighten_key_permissions(path)?;
            return Ok(bytes);
        }
        tracing::warn!(
            path = %path.display(),
            bytes = bytes.len(),
            "the token key is not a 32-byte key, replacing it; stored tokens will be signed out"
        );
        std::fs::remove_file(path)?;
    }

    let key = Aes256Gcm::generate_key(&mut OsRng).to_vec();
    match write_private(path, &key) {
        Ok(()) => Ok(key),
        // Two instances started together: the other one wrote first.
        Err(err) if err.kind() == std::io::ErrorKind::AlreadyExists => {
            let existing = std::fs::read(path)?;
            if existing.len() == KEY_LEN {
                Ok(existing)
            } else {
                Err(CoreError::Crypto {
                    detail: format!("{} is not a {KEY_LEN}-byte key", path.display()),
                })
            }
        }
        Err(err) => Err(err.into()),
    }
}

/// A restored or copied key file may be world-readable; the key protects the
/// token, so its permissions are enforced on every open.
fn tighten_key_permissions(path: &Path) -> Result<(), CoreError> {
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let mut permissions = std::fs::metadata(path)?.permissions();
        if permissions.mode() & 0o777 != 0o600 {
            permissions.set_mode(0o600);
            std::fs::set_permissions(path, permissions)?;
        }
    }
    let _ = path;
    Ok(())
}

fn write_private(path: &Path, bytes: &[u8]) -> std::io::Result<()> {
    let mut options = std::fs::OpenOptions::new();
    options.write(true).create_new(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        options.mode(0o600);
    }

    let mut file = options.open(path)?;
    file.write_all(bytes)?;
    file.sync_all()?;
    Ok(())
}

fn to_hex(bytes: &[u8]) -> String {
    let mut text = String::with_capacity(bytes.len() * 2);
    for byte in bytes {
        text.push(char::from_digit((byte >> 4) as u32, 16).unwrap_or('0'));
        text.push(char::from_digit((byte & 0x0f) as u32, 16).unwrap_or('0'));
    }
    text
}

fn from_hex(text: &str) -> Option<Vec<u8>> {
    if !text.len().is_multiple_of(2) {
        return None;
    }

    text.as_bytes()
        .as_chunks::<2>()
        .0
        .iter()
        .map(|pair| {
            let high = (pair[0] as char).to_digit(16)?;
            let low = (pair[1] as char).to_digit(16)?;
            Some(((high << 4) | low) as u8)
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sealed_tokens_round_trip() {
        let dir = tempfile::tempdir().unwrap();
        let vault = Vault::open(dir.path()).unwrap();

        let sealed = vault.seal("gho_secret").unwrap();
        assert_ne!(sealed, "gho_secret");
        assert_eq!(vault.reveal(&sealed).unwrap(), "gho_secret");
    }

    #[test]
    fn the_key_file_is_created_once_with_owner_only_permissions() {
        let dir = tempfile::tempdir().unwrap();
        let first = Vault::open(dir.path()).unwrap();
        let sealed = first.seal("token").unwrap();

        let second = Vault::open(dir.path()).unwrap();
        assert_eq!(second.reveal(&sealed).unwrap(), "token");

        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let mode = std::fs::metadata(dir.path().join(KEY_FILE_NAME))
                .unwrap()
                .permissions()
                .mode();
            assert_eq!(mode & 0o777, 0o600);
        }
    }

    #[test]
    fn an_existing_key_file_is_tightened() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join(KEY_FILE_NAME);
        Vault::open(dir.path()).unwrap();
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            std::fs::set_permissions(&path, std::fs::Permissions::from_mode(0o644)).unwrap();
            Vault::open(dir.path()).unwrap();
            let mode = std::fs::metadata(&path).unwrap().permissions().mode();
            assert_eq!(mode & 0o777, 0o600);
        }
        let _ = path;
    }

    #[test]
    fn a_corrupt_key_file_is_replaced_instead_of_blocking_startup() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join(KEY_FILE_NAME);
        std::fs::write(&path, "this is not a key").unwrap();

        let vault = Vault::open(dir.path()).unwrap();
        let sealed = vault.seal("token").unwrap();

        assert_eq!(vault.reveal(&sealed).unwrap(), "token");
        assert_eq!(std::fs::read(&path).unwrap().len(), KEY_LEN);
    }

    #[test]
    fn another_key_cannot_read_the_token() {
        let first_dir = tempfile::tempdir().unwrap();
        let second_dir = tempfile::tempdir().unwrap();
        let sealed = Vault::open(first_dir.path()).unwrap().seal("token").unwrap();

        let error = Vault::open(second_dir.path()).unwrap().reveal(&sealed);
        assert!(matches!(error, Err(CoreError::Crypto { .. })));
    }
}
