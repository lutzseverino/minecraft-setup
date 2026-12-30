import Ajv2020 from "ajv/dist/2020.js";
import addFormats from "ajv-formats";

import { fingerprintManifest } from "./canonicalization.mjs";
import { allowsDownload } from "./public-address.mjs";

const WINDOWS_RESERVED_NAMES = new Set(["CON", "PRN", "AUX", "NUL"]);

function createValidator(schema, semantics) {
  const ajv = new Ajv2020({ allErrors: true, strict: true });
  addFormats(ajv);
  const validateSchema = ajv.compile(schema);

  return function validate(document, ...context) {
    if (!validateSchema(document)) {
      return {
        valid: false,
        errors: validateSchema.errors.map((error) => ({
          code: "schema.invalid",
          path: error.instancePath || "/",
          message: error.message ?? "The value does not match the schema.",
        })),
      };
    }

    const errors = semantics(document, ...context);
    return { valid: errors.length === 0, errors };
  };
}

export function createProtocolValidator(schema) {
  return createValidator(schema, validateSemantics);
}

// The caller supplies parsed documents by exact URL. No DNS or HTTP here.
export function createProfileIndexValidator(schema, validateManifest) {
  return createValidator(schema, (index, origin, documents) => {
    const errors = [];
    const ids = new Set();
    const urls = new Set();
    for (const [i, entry] of index.profiles.entries()) {
      const path = `/profiles/${i}`;
      const { profileId, manifestUrl, manifestFingerprint } = entry;
      if (ids.has(profileId)) {
        errors.push(
          error("profile.id.duplicate", path, "Profile IDs must be unique."),
        );
      }
      ids.add(profileId);
      const url = URL.parse(manifestUrl);
      if (
        !url ||
        url.origin !== origin ||
        !publicManifestUrl(manifestUrl, url) ||
        urls.has(url.href)
      ) {
        errors.push(
          error(
            "profile.url.invalid",
            path,
            "Use a distinct public HTTPS manifest URL on the index origin.",
          ),
        );
        continue;
      }
      urls.add(url.href);
      const manifest = documents.get(manifestUrl);
      if (!validateManifest(manifest).valid) {
        errors.push(
          error(
            "profile.manifest.invalid",
            path,
            "Missing or invalid v1 manifest.",
          ),
        );
      } else if (
        manifest.profiles.length !== 1 ||
        manifest.profiles[0].id !== profileId
      ) {
        errors.push(
          error(
            "profile.manifest.profile",
            path,
            "Expected only the indexed profile.",
          ),
        );
      } else if (fingerprintManifest(manifest) !== manifestFingerprint) {
        errors.push(
          error(
            "profile.manifest.fingerprint",
            path,
            "Manifest fingerprint differs from the index.",
          ),
        );
      }
    }
    return errors;
  });
}

function publicManifestUrl(value, url) {
  return (
    allowsDownload(value, url) &&
    !/^\/\.well-known\/minecraft-setup-manager\/(manifest|profiles)\.json$/.test(
      url.pathname,
    )
  );
}

export function validateSemantics(manifest, options = {}) {
  const errors = [];
  const profileIds = new Set();
  const resourceIds = new Set();
  const destinations = new Map();
  const allowLocalDevelopment = options.allowLocalDevelopment === true;

  validateUnicodeNormalization(manifest, "", errors);

  checkPortableName(
    manifest.install.gameDirectoryName,
    "/install/gameDirectoryName",
    errors,
  );

  for (const [index, profile] of manifest.profiles.entries()) {
    if (profileIds.has(profile.id)) {
      errors.push(
        error(
          "profile.id.duplicate",
          `/profiles/${index}/id`,
          "Profile IDs must be unique.",
        ),
      );
    }
    profileIds.add(profile.id);
  }

  for (const [index, resource] of manifest.resources.entries()) {
    const path = `/resources/${index}`;
    if (resourceIds.has(resource.id)) {
      errors.push(
        error(
          "resource.id.duplicate",
          `${path}/id`,
          "Resource IDs must be unique.",
        ),
      );
    }
    resourceIds.add(resource.id);

    for (const profileId of resource.profiles ?? []) {
      if (!profileIds.has(profileId)) {
        errors.push(
          error(
            "resource.profile.unknown",
            `${path}/profiles`,
            `Resource ${resource.id} refers to unknown profile ${profileId}.`,
          ),
        );
      }
    }

    if (resource.fileName != null) {
      checkPortableName(resource.fileName, `${path}/fileName`, errors);
    }

    if (resource.source.kind === "direct") {
      validateDirectUrl(
        resource.source.url,
        path,
        allowLocalDevelopment,
        errors,
      );
    }

    const fileName = resource.fileName;
    checkPortableName(fileName, `${path}/fileName`, errors);
    const key = `${resource.target}\u0000${fileName.toLocaleLowerCase("en-US")}`;
    const existing = destinations.get(key);
    if (existing) {
      errors.push(
        error(
          "resource.destination.overlap",
          path,
          `Resources ${existing.id} and ${resource.id} select the same destination file.`,
        ),
      );
    } else if (!existing) {
      destinations.set(key, resource);
    }
  }

  return errors;
}

function validateDirectUrl(
  urlValue,
  resourcePath,
  allowLocalDevelopment,
  errors,
) {
  const url = URL.parse(urlValue);
  if (url?.username || url?.password) {
    errors.push(
      error(
        "resource.url.credentials",
        `${resourcePath}/source/url`,
        "Direct resource URLs must not contain credentials.",
      ),
    );
  } else if (!allowsDownload(urlValue, url, allowLocalDevelopment)) {
    errors.push(
      error(
        "resource.url.public_https",
        `${resourcePath}/source/url`,
        "Direct resources must use public HTTPS.",
      ),
    );
  }
}

function checkPortableName(value, path, errors) {
  if (value !== value.normalize("NFC")) {
    errors.push(
      error(
        "portable_name.normalization",
        path,
        `${value} must use Unicode NFC normalization.`,
      ),
    );
  }
  if (Buffer.byteLength(value, "utf8") > 200) {
    errors.push(
      error(
        "portable_name.too_long",
        path,
        `${value} exceeds the 200-byte portable name limit.`,
      ),
    );
  }
  const stem = value.split(".", 1)[0].toUpperCase();
  const numberedDevice = /^(COM|LPT)[1-9]$/.test(stem);
  if (WINDOWS_RESERVED_NAMES.has(stem) || numberedDevice) {
    errors.push(
      error(
        "portable_name.reserved",
        path,
        `${value} is reserved by Windows and is not a portable name.`,
      ),
    );
  }
}

function error(code, path, message) {
  return { code, path, message };
}

function validateUnicodeNormalization(value, path, errors) {
  if (typeof value === "string") {
    if (value !== value.normalize("NFC")) {
      errors.push(
        error(
          "text.normalization",
          path || "/",
          "Protocol strings must use Unicode NFC normalization.",
        ),
      );
    }
    return;
  }
  if (Array.isArray(value)) {
    value.forEach((item, index) => {
      validateUnicodeNormalization(item, `${path}/${index}`, errors);
    });
    return;
  }
  if (value && typeof value === "object") {
    for (const [key, item] of Object.entries(value)) {
      validateUnicodeNormalization(item, `${path}/${key}`, errors);
    }
  }
}
