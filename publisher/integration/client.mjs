import { createHash } from "node:crypto";
import { connect } from "node:net";
import { deflateSync, inflateSync } from "node:zlib";

function offlineBytes(name) {
  const uuid = createHash("md5").update(`OfflinePlayer:${name}`).digest();
  uuid[6] = (uuid[6] & 15) | 48;
  uuid[8] = (uuid[8] & 63) | 128;
  return uuid;
}
export function offlineId(name) {
  return offlineBytes(name)
    .toString("hex")
    .replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, "$1-$2-$3-$4-$5");
}

function int(value) {
  const bytes = [];
  while (value >= 128) {
    bytes.push((value & 127) | 128);
    value >>>= 7;
  }
  bytes.push(value);
  return Buffer.from(bytes);
}
function string(text) {
  const data = Buffer.from(text);
  return Buffer.concat([int(data.length), data]);
}

class Reader {
  offset = 0;
  constructor(bytes) {
    this.bytes = bytes;
  }
  int() {
    let result = 0;
    for (let shift = 0; shift < 35; shift += 7) {
      const byte = this.bytes.readUInt8(this.offset++);
      result |= (byte & 127) << shift;
      if (byte < 128) return result;
    }
    throw new Error("Invalid VarInt");
  }
  take(size) {
    const start = this.offset;
    this.offset += size;
    return this.bytes.subarray(start, this.offset);
  }
  utf() {
    return this.take(this.take(2).readUInt16BE()).toString();
  }
  // Network NBT has an unnamed root. Consume non-text metadata too.
  tag(type = this.take(1)[0]) {
    switch (type) {
      case 8:
        return this.utf();
      case 9: {
        const element = this.take(1)[0];
        return Array.from({ length: this.take(4).readInt32BE() }, () =>
          this.tag(element),
        );
      }
      case 10: {
        const value = Object.create(null);
        for (let child = this.take(1)[0]; child; child = this.take(1)[0]) {
          value[this.utf()] = this.tag(child);
        }
        return value;
      }
      case 7:
      case 11:
      case 12:
        return this.take(
          this.take(4).readInt32BE() * { 7: 1, 11: 4, 12: 8 }[type],
        );
      default: {
        const size = [0, 1, 2, 4, 8, 4, 8][type];
        if (!size) throw new Error(`Unknown NBT tag ${type}`);
        return this.take(size);
      }
    }
  }
  component() {
    const spans = [];
    function append(node, color) {
      if (Array.isArray(node)) {
        for (const child of node) append(child, color);
      } else if (typeof node === "string") {
        if (node) spans.push({ text: node, color });
      } else {
        const style = node.color ?? color;
        append(node.text ?? node.translate ?? node[""] ?? "", style);
        if (node.with) append(node.with, style);
        if (node.extra) append(node.extra, style);
      }
    }
    append(this.tag());
    return { text: spans.map((s) => s.text).join(""), spans };
  }
}

export class Player {
  position = Buffer.alloc(32);
  phase = "login";
  buffer = Buffer.alloc(0);
  threshold = -1;
  messages = [];

  constructor(port, name, locale) {
    this.locale = locale;
    this.socket = connect(port, "127.0.0.1");
    this.socket.on("data", (data) => {
      try {
        this.receive(data);
      } catch (error) {
        this.socket.destroy(error);
      }
    });
    this.socket.on("error", (error) => {
      this.error = error;
    });
    this.socket.on("close", () => {
      this.error ??= new Error("Socket closed");
      this.pending?.();
    });
    const address = Buffer.alloc(2);
    address.writeUInt16BE(port);
    this.send(0, int(777), string("127.0.0.1"), address, int(2));
    this.send(0, string(name), offlineBytes(name));
  }

  send(id, ...fields) {
    let body = Buffer.concat([int(id), ...fields]);
    if (this.threshold >= 0) {
      body =
        body.length >= this.threshold
          ? Buffer.concat([int(body.length), deflateSync(body)])
          : Buffer.concat([int(0), body]);
    }
    this.socket.write(Buffer.concat([int(body.length), body]));
  }

  receive(data) {
    this.buffer = Buffer.concat([this.buffer, data]);
    while (this.buffer.length) {
      // A TCP read can split even the length VarInt.
      const end = this.buffer.findIndex((byte) => byte < 128);
      if (end < 0) break;
      const frame = new Reader(this.buffer);
      const size = frame.int();
      if (this.buffer.length < frame.offset + size) break;
      let body = frame.take(size);
      this.buffer = this.buffer.subarray(frame.offset);
      if (this.threshold >= 0) {
        const compressed = new Reader(body);
        const length = compressed.int();
        body = body.subarray(compressed.offset);
        if (length) body = inflateSync(body, { maxOutputLength: length });
      }
      const packet = new Reader(body);
      this.packet(packet.int(), packet);
    }
    this.pending?.();
  }

  // Packet IDs from the 26.3 vanilla data generator (protocol 777).
  packet(id, p) {
    const payload = p.bytes.subarray(p.offset);
    if (this.phase === "login") {
      if (id === 0) throw new Error(p.take(p.int()).toString());
      if (id === 3) this.threshold = p.int();
      if (id === 2) {
        this.send(3);
        this.phase = "configuration";
        // client_information: locale, view, chat, colors, skin, hand, filtering, listing, particles
        this.send(
          0,
          string(this.locale),
          Buffer.from([2, 0, 1, 127, 1, 0, 1, 0]),
        );
      }
    } else if (this.phase === "configuration") {
      if (id === 2) this.disconnect = p.component();
      if (id === 19) throw new Error("Unexpected configuration dialog");
      if (id === 15) this.send(7, payload);
      if (id === 4 || id === 5) this.send(id, payload);
      if (id === 3) {
        this.send(3);
        this.phase = "play";
      }
    } else {
      if (id === 50) this.joined = true;
      if (id === 45) this.send(28, payload);
      if (id === 62) this.send(45, payload);
      if (id === 73) this.teleport(p);
      if (id === 124) this.messages.push(p.component());
      if (id === 32) this.disconnect = p.component();
    }
  }

  teleport(p) {
    const teleport = int(p.int());
    // Protocol 777 acknowledges the absolute position and rotation.
    const position = p.take(24);
    p.take(24); // velocity
    const next = Buffer.concat([position, p.take(8)]);
    const relative = p.take(4).readInt32BE();
    for (let i = 0; i < 3; i++) {
      const offset = i * 8;
      if (relative & (1 << i))
        next.writeDoubleBE(
          next.readDoubleBE(offset) + this.position.readDoubleBE(offset),
          offset,
        );
    }
    for (const [mask, offset] of [
      [8, 24],
      [16, 28],
    ]) {
      if (relative & mask)
        next.writeFloatBE(
          next.readFloatBE(offset) + this.position.readFloatBE(offset),
          offset,
        );
    }
    this.position = next;
    this.send(0, teleport, next);
  }

  wait(expected, condition) {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => this.pending(true), 10000);
      this.pending = (timeout) => {
        const ready = condition();
        if (!ready && !timeout && !this.disconnect && !this.error) return;
        clearTimeout(timer);
        this.pending = null;
        if (ready) resolve(ready);
        else
          reject(
            new Error(
              `Expected ${expected}, actual ${JSON.stringify({ phase: this.phase, messages: this.messages, disconnect: this.disconnect, error: this.error?.message })}`,
            ),
          );
      };
      this.pending();
    });
  }
  prompt(command, count) {
    return this.wait(
      `joined and awaiting ${command}`,
      () =>
        this.joined &&
        this.messages.filter((m) => m.text.includes(command)).length >= count,
    );
  }
  message(text) {
    return this.wait(text, () =>
      this.messages.find((m) => m.text.includes(text)),
    );
  }
  command(text) {
    this.send(7, string(text));
  }
  kick() {
    return this.wait("disconnect packet", () => this.disconnect);
  }
  close() {
    this.socket.destroy();
  }
}
