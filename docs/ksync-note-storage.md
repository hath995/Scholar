# Boox note storage: scribble notes, annotations, and `.ksync`

Investigated on a Note Air 2 (Android 11, firmware 202308). All paths are on shared
storage and readable with `MANAGE_EXTERNAL_STORAGE` (the app requests it on first launch).

## Note index (all note kinds)

`content://com.onyx.android.sdk.note.ContentProvider/NoteModel` — exported, no permission
needed. Key columns: `id`, `uniqueId` (32-hex condensed UUID), `title`, `type`,
`pageNameList` (pageUUID list), `notePageInfo` (JSON: `pageInfoMap` with per-page
width/height/layers), `richTextPageNameList` (typed-text pages), `updatedAt`.

`type=1` is a scribble note. `source=Local` means device-only.

## Scribble ink: `/storage/emulated/0/.ksync/point/`

```
/storage/emulated/0/.ksync/point/<uniqueId>/<pageKey>/<pageKey>#<pointsDocUUID>#points
```

`<pageKey>` is either a pageUUID (dashed) or a plain page number, depending on note
generation. Some notes have an empty `point/<uniqueId>/` dir (no ink on disk) even
though `NoteModel` lists them — check for actual `#points` files, not just the dir.

Big-endian binary, verified against real notes by `ScribbleStore.parsePoints`:

```
u32   version (=1)
36B   pageUUID (ASCII, NUL-padded)
36B   pointsDocUUID
      ... stroke data: per stroke, u32 pointCount then pointCount * 16B points ...
      ... points: f32 x, f32 y, u8 tiltX, u8 tiltY, u16 pressure, u32 time (ms) ...
u32   indexStart        (at file end)
      at indexStart, repeated 44B index entries:
          36B strokeUUID, u32 offset, u32 size
```

Stroke coordinates are in page space ~1860x2480 (device canvas 1404x1872 is the same
space scaled). Pressure is 0..65535.

## Per-stroke metadata: Couchbase Lite 2.x

```
/storage/emulated/0/.ksync/couch/share_user-<uniqueId>.cblite2/db.sqlite3
```

- `kv_default`: `key` = strokeUUID, `body` = Fleece doc, `flags=0`.
- `kv_info.SharedKeys` lists property names: `pageUniqueId`, `color`, `resource`,
  `thickness`, `boundingRect`, `createdAt`, `updatedAt`, `shapeType`,
  `shapeCreateArgs`, `shapeLineStyle`, `shapeStatus`.
- Decoding Fleece is optional; for OCR we render every stroke as a uniform polyline.
  Pen width/color fidelity would need a Fleece decoder.

## PDF-book annotations (kreader)

```
/storage/emulated/0/.ksync/document/<docId>/shape/<pageUUID>#<shapeDocUUID>#<timestamp>.zip
/storage/emulated/0/.ksync/document/<docId>/toc/pb        (annotation index, protobuf)
/storage/emulated/0/.ksync/document/<docId>/pageModel/pb  (page model, protobuf)
/storage/emulated/0/.ksync/couch/share_user-READER_LIBRARY.cblite2/db.sqlite3  (book library, no kv_default)
```

`ReaderNoteContentProviderImpl` exists in kreader but its authority did not resolve
via adb. The `.zip` shape files are the annotation payloads (zip containers, likely
containing the same points/Fleece layout).

## Other `.ksync` content

`resource/` (attachments/images), `cache/`, `NetDisk/`, `share_user/` (global cblite).

`/storage/emulated/0/note/*.pdf` are exported PDF notebooks, not the note database.
No real `.note` files exist on this device; the earlier hit was the app data dir name.

## Agent tool

`scribble` (`ScribbleTool` + `ScribbleStore`) exposes `list` / `info` / `ocr` / `render`
using the above: provider lookup by `id`/`title` -> `uniqueId` -> page dirs -> `#points`
-> Canvas render -> vision OCR.

## Text insertion into scribble notes (tested 2026-10-05)

`com.onyx.android.note/.note.ui.InsertIntoNoteActivity` accepts
`ACTION_SEND text/plain` (and `ACTION_VIEW` for image/pdf/epub files):

```
am start -a android.intent.action.SEND -t text/plain \
  -n com.onyx.android.note/.note.ui.InsertIntoNoteActivity \
  --es android.intent.extra.TEXT 'your text'
```

It opens a note picker; tapping a scribble note opens `ScribbleActivity` with the
text already committed as a `TextShape` text box (no confirm needed; BACK closes
the keyboard, tapping canvas deselects). There is no extra to preselect the target
note — the picker tap is required.

Persistence: on exit, the text box is saved as a zip at
`/storage/emulated/0/.ksync/document/<uniqueId>/shape/<page>#<docUUID>#<ts>.zip`.
The zip holds one entry with readable JSON metadata (`fontFace`, `textSize`,
`textWidth/Height`, `boundingRect`, `alignType`, `borderColor`...) plus the raw
UTF-8 text — searchable with grep. `NoteModel.updatedAt` bumps;
`richTextPageNameList` stays empty (text boxes are shapes, not rich-text pages).
Undo (toolbar arrow) removes recently inserted boxes; empty text boxes do NOT
auto-delete.

The same shape-zip layout is used for scribble notes, not just PDF books —
`document/<noteUniqueId>/` mirrors every scribble note.

## Creating notes (tested 2026-10-05)

- `content insert` on `NoteModel` creates a row with `uniqueId=NULL` — an invalid
  shell that must be deleted; do NOT use it to create notes.
- `am start -a com.onyx.intent.action.QUICK_NOTE` creates a valid scribble note
  (auto-titled `Notebook-N`, valid `uniqueId`) and opens it. Closing the editor
  registers it.
- Renaming works via the provider: `content update .../NoteModel --bind title:s:... --where id=N`.

Shape zips are deflate-compressed — `grep` finds nothing; use `unzip -p | strings`.

## Not solved

- Full fidelity (pen width/color/eraser) needs Fleece decoding of the cblite docs.
- Typed text boxes: insertion works via the share target above, but the placement
  position is fixed by Notes (top-left area) and the target note can only be chosen
  by a UI tap in the picker — not scriptable without an accessibility service.
- Reader annotation `.zip` payloads and `toc/pb` protobuf schemas are not decoded yet.
