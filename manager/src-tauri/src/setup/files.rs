use std::fs;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::manifest::schema::ManifestResourceHashes;
use crate::minecraft::managed_resources::file_matches_hashes;
use crate::system::{atomic_file, path_safety, problem};

use super::step;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Change {
    path: PathBuf,
    old: Option<ManifestResourceHashes>,
    new: Option<ManifestResourceHashes>,
}

pub struct Staging {
    pub dir: PathBuf,
    pub changes: Vec<Change>,
}

impl Staging {
    pub fn begin(dir: PathBuf) -> Result<Self, String> {
        if exists(&dir)? {
            fs::remove_dir_all(&dir)
                .map_err(|e| format!("Could not clear the setup folder: {e}"))?;
        }
        fs::create_dir_all(&dir).map_err(|e| format!("Could not create the setup folder: {e}"))?;
        atomic_file::sync_parent(&dir)?;
        Ok(Self {
            dir,
            changes: Vec::new(),
        })
    }

    pub fn add(
        &mut self,
        path: &Path,
        old: Option<ManifestResourceHashes>,
        new: Option<ManifestResourceHashes>,
    ) -> PathBuf {
        let staged = self.dir.join(format!("{}.new", self.changes.len()));
        self.changes.push(Change {
            path: path.into(),
            old,
            new,
        });
        staged
    }

    pub fn write(
        &mut self,
        path: &Path,
        original: Option<&[u8]>,
        contents: &[u8],
    ) -> Result<(), String> {
        let staged = self.add(path, original.map(hashes), Some(hashes(contents)));
        atomic_file::write(&staged, contents, "staged setup file")?;
        step()
    }

    pub fn check(&self) -> Result<(), String> {
        path_safety::reject_symlink(&self.dir, "setup folder")?;
        for change in &self.changes {
            let path = &change.path;
            check_path(path)?;
            let matches = match &change.old {
                Some(old) => exists(path)? && file_matches_hashes(path, old)?,
                None => !exists(path)?,
            };
            if !matches {
                return Err(format!(
                    "{} changed during setup. Check the file and try again.",
                    path.display()
                ));
            }
        }
        Ok(())
    }

    pub fn swap(&self) -> Result<(), String> {
        for (i, change) in self.changes.iter().enumerate() {
            let path = &change.path;
            check_path(path)?;
            if let Some(old) = &change.old {
                let backup = self.dir.join(format!("{i}.old"));
                atomic_file::replace_file(path, &backup, "previous setup file")?;
                step()?;
                // The player may have edited this file while we checked the others.
                if !file_matches_hashes(&backup, old)? {
                    return Err(format!(
                        "{} changed during setup. Check the file and try again.",
                        path.display()
                    ));
                }
            }
            if change.new.is_some() {
                if exists(path)? {
                    return Err(format!("{} appeared during setup.", path.display()));
                }
                atomic_file::replace_file(&self.dir.join(format!("{i}.new")), path, "setup file")?;
                step()?;
            }
        }
        Ok(())
    }

    pub fn undo(&self, game: &Path) -> Result<(), String> {
        for (i, change) in self.changes.iter().enumerate().rev() {
            let path = &change.path;
            let relative = path
                .strip_prefix(game)
                .map_err(|_| "Invalid setup file location.")?;
            if !(1..=2).contains(&relative.components().count()) {
                return Err("Invalid setup file location.".into());
            }
            for component in relative.iter() {
                path_safety::validate_portable_component(
                    component.to_str().ok_or("Invalid setup path.")?,
                    "setup path",
                )?;
            }
            check_path(path)?;
            let backup = self.dir.join(format!("{i}.old"));
            path_safety::reject_symlink(&backup, "previous setup file")?;
            // No backup means the old file never moved, or we already put it back.
            if change.old.is_some() && !exists(&backup)? {
                atomic_file::sync_parent(path)?;
                continue;
            }
            // An addition still in staging never reached the game.
            if change.old.is_none() && exists(&self.dir.join(format!("{i}.new")))? {
                continue;
            }
            if exists(path)? {
                let Some(new) = &change.new else { continue };
                if !file_matches_hashes(path, new)? {
                    continue;
                }
            }
            if change.old.is_some() {
                atomic_file::replace_file(&backup, path, "previous setup file")?;
            } else if exists(path)? {
                fs::remove_file(path).map_err(|e| {
                    problem::file_error(&e, format!("Could not remove {}: {e}", path.display()))
                })?;
            }
            atomic_file::sync_parent(path)?;
            step()?;
        }
        Ok(())
    }
}

fn hashes(bytes: &[u8]) -> ManifestResourceHashes {
    ManifestResourceHashes {
        sha256: Some(crate::minecraft::managed_resources::hex_digest(
            &Sha256::digest(bytes),
        )),
        sha512: None,
    }
}

pub fn setup_dir(game: &Path) -> Result<PathBuf, String> {
    let dir = game
        .parent()
        .ok_or("Missing server folder.")?
        .with_extension("setup");
    path_safety::reject_symlink(&dir, "setup folder")?;
    Ok(dir)
}

fn check_path(path: &Path) -> Result<(), String> {
    path_safety::reject_symlink(
        path.parent().ok_or("Missing file folder.")?,
        "setup file folder",
    )?;
    path_safety::reject_symlink(path, "setup file")
}

pub fn exists(path: &Path) -> Result<bool, String> {
    path.try_exists()
        .map_err(|e| format!("Could not check {}: {e}", path.display()))
}
