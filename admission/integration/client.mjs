import { Player } from "../../publisher/integration/client.mjs";

function varint(value) {
  const bytes = [];
  while (value >= 128) {
    bytes.push((value & 127) | 128);
    value >>>= 7;
  }
  bytes.push(value);
  return Buffer.from(bytes);
}

function short(text) {
  const data = Buffer.from(text);
  const size = Buffer.alloc(2);
  size.writeUInt16BE(data.length);
  return Buffer.concat([size, data]);
}

function prefixed(data) {
  return Buffer.concat([varint(data.length), data]);
}

// Every object in a decoded NBT tree, whatever wraps it.
export function* nodes(value) {
  if (!value || typeof value !== "object" || Buffer.isBuffer(value)) return;
  if (!Array.isArray(value)) yield value;
  for (const child of Object.values(value)) yield* nodes(child);
}

export function plain(node) {
  if (typeof node === "string") return node;
  if (Array.isArray(node)) return node.map(plain).join("");
  if (!node || typeof node !== "object") return "";
  return plain(node.text ?? node[""] ?? "") + plain(node.extra ?? "");
}

/** The publisher's test client, plus login refusals, dialogs and click actions. */
export class Guest extends Player {
  dialogs = [];
  chat = [];

  packet(id, p) {
    if (this.phase === "login" && id === 0) {
      const text = JSON.parse(p.take(p.int()).toString());
      this.disconnect = { text: plain(text) };
      return;
    }
    if (this.phase === "configuration" && id === 19) {
      this.dialogs.push(p.tag());
      return;
    }
    if (this.phase === "play" && id === 124) {
      const copy = new p.constructor(p.bytes);
      copy.offset = p.offset;
      this.chat.push(copy.tag());
    }
    super.packet(id, p);
  }

  dialog(count = 1) {
    return this.wait(`dialog ${count}`, () => this.dialogs[count - 1]);
  }

  /** Submits a dialog with the same answer in every input. */
  answer(dialog, value) {
    const inputs = [...nodes(dialog.inputs)].filter((node) => node.key);
    // Submit is the first custom action; AuthMe adds cancel and recovery after it.
    const action = [...nodes(dialog)].find(
      (node) =>
        typeof node.id === "string" && /(^|:)dynamic\/custom$/.test(node.type),
    );
    if (!inputs.length || !action)
      throw new Error(
        `Expected a dialog with inputs, actual ${JSON.stringify(dialog)}`,
      );
    const fields = inputs.map(({ key }) =>
      Buffer.concat([Buffer.from([8]), short(key), short(value)]),
    );
    const tag = Buffer.concat([Buffer.from([10]), ...fields, Buffer.from([0])]);
    this.send(8, prefixed(Buffer.from(action.id)), prefixed(tag));
  }
}
