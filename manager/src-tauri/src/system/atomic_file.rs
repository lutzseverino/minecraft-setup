use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use super::{path_safety, problem};

pub fn write(path: &Path, contents: &[u8], description: &str) -> Result<(), String> {
    prepare(path, contents, description)?.publish()
}

pub struct PreparedWrite {
    temp: PathBuf,
    target: PathBuf,
    description: String,
}

impl PreparedWrite {
    pub fn publish(self) -> Result<(), String> {
        self.rename()?;
        sync_parent(&self.target)
    }

    pub fn rename(&self) -> Result<(), String> {
        rename(&self.temp, &self.target, &self.description)
    }
}

impl Drop for PreparedWrite {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.temp);
    }
}

pub fn prepare(path: &Path, contents: &[u8], description: &str) -> Result<PreparedWrite, String> {
    let parent = path
        .parent()
        .ok_or_else(|| format!("Could not find the folder for the {description}."))?;
    fs::create_dir_all(parent).map_err(|error| {
        format!(
            "Could not create the folder for the {description} at {}: {error}",
            parent.display()
        )
    })?;
    path_safety::reject_symlink(path, description)?;

    let write = PreparedWrite {
        temp: temporary_sibling(path),
        target: path.into(),
        description: description.into(),
    };
    write_temporary(&write.temp, contents, description)?;
    Ok(write)
}

pub fn replace_file(source: &Path, target: &Path, description: &str) -> Result<(), String> {
    rename(source, target, description)?;
    sync_parent(target)?;
    if source.parent() != target.parent() {
        sync_parent(source)?;
    }
    Ok(())
}

fn rename(source: &Path, target: &Path, description: &str) -> Result<(), String> {
    path_safety::reject_symlink(source, description)?;
    path_safety::reject_symlink(target, description)?;
    fs::rename(source, target).map_err(|error| {
        let message = format!(
            "Could not install the {description} at {}: {error}",
            target.display()
        );
        problem::file_error(&error, message)
    })
}

pub fn sync_parent(path: &Path) -> Result<(), String> {
    #[cfg(unix)]
    if let Some(parent) = path.parent() {
        fs::File::open(parent)
            .and_then(|dir| dir.sync_all())
            .map_err(|error| format!("Could not sync {}: {error}", parent.display()))?;
    }
    #[cfg(not(unix))]
    let _ = path;
    Ok(())
}

fn write_temporary(path: &Path, contents: &[u8], description: &str) -> Result<(), String> {
    let mut file = OpenOptions::new()
        .create_new(true)
        .write(true)
        .open(path)
        .map_err(|error| format!("Could not create a temporary {description}: {error}"))?;
    file.write_all(contents)
        .map_err(|error| format!("Could not write the temporary {description}: {error}"))?;
    file.sync_all()
        .map_err(|error| format!("Could not finish writing the temporary {description}: {error}"))
}

fn temporary_sibling(path: &Path) -> PathBuf {
    let file_name = path
        .file_name()
        .and_then(|name| name.to_str())
        .unwrap_or("file");
    let unique = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_nanos())
        .unwrap_or_default();
    path.with_file_name(format!(
        ".minecraft-setup-manager-{file_name}-{}-{unique}.tmp",
        std::process::id()
    ))
}

#[cfg(test)]
mod tests {
    use std::env;

    use super::*;

    #[test]
    fn atomically_creates_and_replaces_a_file() {
        let root = env::temp_dir().join(format!(
            "minecraft-setup-manager-atomic-file-{}",
            std::process::id()
        ));
        fs::create_dir_all(&root).expect("create test root");
        let path = root.join("state.json");

        write(&path, b"first", "test state").expect("create file");
        write(&path, b"second", "test state").expect("replace file");

        assert_eq!(fs::read(path).expect("read file"), b"second");
    }
}
