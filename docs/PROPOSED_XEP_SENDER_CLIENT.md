# Proposed XEP for message sender diagnostics

This is a local Monogram proposal. It has no XSF assignment or approval.

## Purpose

When a message cannot be read, a user needs to identify the sending client as
it was at send time. [Software Version](https://xmpp.org/extensions/xep-0092.html)
and [Software Information](https://xmpp.org/extensions/xep-0232.html) describe
a responding entity. A resource may already have disconnected or upgraded when
an archived message is opened. Neither mechanism binds that information to an
individual archived message.

## Discovery and versioning

Clients advertise `urn:monogram:client:0` in service discovery. They may include
the extension without a prior query, including in multi-user rooms where readers
are unknown. Existing clients can ignore it. Additive attributes are optional.
An incompatible format requires a new namespace.

## Wire format

A sender may attach one empty `client` element directly to a user-content
`message`. The element is a sibling of the encrypted envelope. It belongs on the
original message inside a forwarded stanza, never on a carbon or archive wrapper.
Keep the normal body, IDs, fallback, encryption and routing unchanged.

```xml
<message xmlns="jabber:client" type="chat" id="a"
         from="alice@example.org/laptop" to="bob@example.org">
  <body>Hello</body>
  <client xmlns="urn:monogram:client:0" platform="desktop" version="0.3.0"
          os="ZenOS 26.11" device="1234"/>
</message>
```

This example abbreviates the encrypted content. The actual envelope must satisfy
the negotiated encryption protocol.

```xml
<message xmlns="jabber:client" type="chat" id="b"
         from="alice@example.org/phone" to="bob@example.org">
  <encrypted xmlns="urn:xmpp:omemo:2">
    <header sid="2345"><!-- encrypted keys omitted --></header>
    <payload>...</payload>
  </encrypted>
  <client xmlns="urn:monogram:client:0" platform="mobile" version="0.2.271"
          os="Android 16" device="2345"/>
</message>
```

- `platform` must be `mobile` or `desktop`.
- `version` must start with an ASCII digit. It may contain up to 32 ASCII
  letters, digits and characters from `.+_-` in total.
- `os` gives the OS release or distribution. It must start with an ASCII
  letter or digit and contain at most 80 ASCII letters, digits, spaces or
  characters from `._+/(),'-`.
- `device` gives the sender's public protocol device number, written in decimal
  from 1 to 2147483647 without leading zeros. On encrypted messages it must
  agree with the outer sender device number (`header/@sid`) for the actual
  sending protocol. A plaintext sender may omit it if no number is available.
  A device number alone does not establish an identity.

## Receiving and storage

Read the original outer message even when decryption fails. Preserve valid
fields with the local message through archive sync, restarts and later successful
decryption. Show them as self-reported information in message details. Old
messages without the extension retain their existing behavior.

Ignore the whole extension on duplicate elements, invalid or missing required
fields, nested content or an inconsistent encrypted sender number. Ignore unknown
attributes. Do not send an error or reject the enclosing message for a diagnostic
failure. Never substitute fields from quoted text or a forwarded wrapper. Keep
the extension out of message identifiers, search text, key selection, trust
decisions and receipts.

## Privacy and integrity

The extension is visible to the server, archive operators and recipients,
including everyone able to read a room's stanzas. It can reveal a software
version and link activity across messages and rooms. Never include a hostname,
hardware identifier, account name, secret key or fingerprint. Treat the values
as editable by intermediaries even if the body uses
[OMEMO](https://xmpp.org/extensions/xep-0384.html) or
[Stanza Content Encryption](https://xmpp.org/extensions/xep-0420.html).
A server can strip the extension. Never infer past versions from a current
resource or act on a version string from a chat as an update source.

## Interoperability vectors

1. Receive the first example live and through an archive. Show the same message
   body and a desktop device numbered 1234 on both paths.
2. With no usable recipient key, keep the second example's mobile diagnostics
   on the unavailable message. A successful retry preserves those fields.
3. Change the second example's device to 1234, omit it or repeat the element.
   Process the message normally and omit the diagnostic information.
4. Send plaintext without a device and then without the entire extension.
   Both messages remain readable. The first can display the version and OS.
5. Supply nested content, markup in the OS label, version text over 32 bytes
   or device 2147483648. The diagnostic fields are discarded.
