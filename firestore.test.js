const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");
const firebase = require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/app");
require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/firestore");
const { FieldValue } = firebase.firestore;

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validWorkspace(uid) {
  return {
    userId: uid,
    seeded: false,
    displayName: "Alice",
    createdAt: FieldValue.serverTimestamp(),
    updatedAt: FieldValue.serverTimestamp(),
  };
}

function validNode(overrides = {}) {
  return {
    kind: "file",
    type: "doc",
    name: "Welcome to Lumen",
    parent: "root",
    fav: true,
    tags: ["guide"],
    trashed: false,
    opened: 1700000000000,
    content: { html: "<h1>Welcome</h1>" },
    history: [],
    createdAt: FieldValue.serverTimestamp(),
    updatedAt: FieldValue.serverTimestamp(),
    ...overrides,
  };
}

function validMessage(overrides = {}) {
  return {
    folder: "inbox",
    from: "Ava Chen <ava@sample.lumen>",
    to: "me",
    subject: "Q3 planning deck",
    body: "Could you take a look before Thursday?",
    unread: true,
    sample: true,
    sentAtMs: 1700000000000,
    createdAt: FieldValue.serverTimestamp(),
    updatedAt: FieldValue.serverTimestamp(),
    ...overrides,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

// --- UNAUTHENTICATED TESTS ---
test("Unauthenticated user: cannot read or write workspaces, nodes, or messages", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("nodes").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("messages").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).set(validWorkspace(ALICE_UID)));
});

// --- CROSS-USER ISOLATION TESTS ---
test("Cross-user isolation: Bob cannot read, list, create, update, or delete Alice's data", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).set(validWorkspace(ALICE_UID)));
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("nodes").doc("doc_1").set(validNode())
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("messages").doc("msg_1").set(validMessage())
  );

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("nodes").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("nodes").doc("doc_1").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("nodes").doc("doc_2").set(validNode())
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("nodes").doc("doc_1").update({
      name: "Hacked",
      updatedAt: FieldValue.serverTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("nodes").doc("doc_1").delete()
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("messages").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("messages").doc("msg_1").delete()
  );
});

// --- PARENT GATE & BATCH SEEDING TESTS ---
test("Parent gate: creating node without workspace fails unless batched with workspace", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("nodes").doc("doc_orphan").set(validNode())
  );

  // Batch creating workspace + initial node passes existsAfter
  const batch = aliceDb.batch();
  batch.set(aliceDb.collection("users").doc(ALICE_UID), validWorkspace(ALICE_UID));
  batch.set(
    aliceDb.collection("users").doc(ALICE_UID).collection("nodes").doc("doc_1"),
    validNode()
  );
  await assertSucceeds(batch.commit());
});

// --- OWNER CRUD & ACTION-BASED UPDATE TESTS ---
test("Owner CRUD: Alice can list, update allowed actions, trash, restore, and delete her nodes", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).set(validWorkspace(ALICE_UID)));
  const nodeRef = aliceDb.collection("users").doc(ALICE_UID).collection("nodes").doc("sheet_1");
  await assertSucceeds(
    nodeRef.set(validNode({ type: "sheet", name: "Budget 2026", content: { cells: { A1: { v: "100" } } } }))
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("nodes").get());

  // Content + history save
  await assertSucceeds(
    nodeRef.update({
      content: { cells: { A1: { v: "200" } } },
      history: [{ t: 1700000001000, content: { cells: { A1: { v: "100" } } } }],
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Rename / fav / tags
  await assertSucceeds(
    nodeRef.update({
      name: "Budget Q3",
      fav: false,
      tags: ["work", "finance"],
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Move to folder
  await assertSucceeds(
    nodeRef.update({
      parent: "folder_projects",
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Trash & restore
  await assertSucceeds(
    nodeRef.update({
      trashed: true,
      trashedAt: 1700000002000,
      updatedAt: FieldValue.serverTimestamp(),
    })
  );
  await assertSucceeds(
    nodeRef.update({
      trashed: false,
      trashedAt: null,
      parent: "root",
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  await assertSucceeds(nodeRef.delete());
});

// --- DIRTY DOZEN: SHADOW UPDATE, IMMUTABILITY, BOUNDS, POISONING ---
test("Dirty Dozen: rejects ghost fields, immutable mutation, invalid enum, and oversized strings", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).set(validWorkspace(ALICE_UID)));

  // Ghost field on create
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("nodes")
      .doc("bad_ghost")
      .set({ ...validNode(), isAdmin: true })
  );

  // Oversized name (> 120 chars)
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("nodes")
      .doc("bad_size")
      .set(validNode({ name: "a".repeat(121) }))
  );

  // Invalid ID poisoning
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("nodes")
      .doc("bad$id!")
      .set(validNode())
  );

  // Valid create, then immutable kind/createdAt tampering + ghost field update
  const ref = aliceDb.collection("users").doc(ALICE_UID).collection("nodes").doc("node_ok");
  await assertSucceeds(ref.set(validNode()));

  await assertFails(
    ref.update({
      kind: "folder",
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  await assertFails(
    ref.update({
      createdAt: new Date(100000),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  await assertFails(
    ref.update({
      name: "Okay",
      shadowKey: 123,
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Invalid message folder
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("messages")
      .doc("bad_msg")
      .set(validMessage({ folder: "spam" }))
  );
});

// --- USER PROFILE & UNIQUE @lumen.com ADDRESS REGISTRY TESTS ---
test("LumenAddressClaim: enforces global uniqueness, atomic profile link, swap/release, and blocks scraping or spoofing", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Unauthenticated caller cannot check or list addresses
  await assertFails(unauthDb.collection("lumenAddresses").doc("alice.morgan").get());
  await assertFails(unauthDb.collection("lumenAddresses").get());

  // Listing /lumenAddresses is blocked even for signed-in users (prevents enumeration)
  await assertFails(aliceDb.collection("lumenAddresses").get());

  // Creating user profile with a handle WITHOUT matching /lumenAddresses/{handle} claim fails getAfter check
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      ...validWorkspace(ALICE_UID),
      lumenHandle: "alice.morgan",
      lumenEmail: "alice.morgan@lumen.com",
    })
  );

  // Atomically reading & creating /lumenAddresses/alice.morgan + /users/{aliceUid} succeeds
  await assertSucceeds(
    aliceDb.runTransaction(async (tx) => {
      const userRef = aliceDb.collection("users").doc(ALICE_UID);
      const claimRef = aliceDb.collection("lumenAddresses").doc("alice.morgan");
      const userSnap = await tx.get(userRef);
      const claimSnap = await tx.get(claimRef);
      if (userSnap.exists || claimSnap.exists) throw new Error("unexpected");
      tx.set(claimRef, {
        handle: "alice.morgan",
        email: "alice.morgan@lumen.com",
        ownerUid: ALICE_UID,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(userRef, {
        ...validWorkspace(ALICE_UID),
        contactEmail: "alice@gmail.com",
        lumenHandle: "alice.morgan",
        lumenEmail: "alice.morgan@lumen.com",
      });
    })
  );

  // Bob CANNOT claim or overwrite Alice's already-taken handle
  await assertFails(
    bobDb.collection("lumenAddresses").doc("alice.morgan").set({
      handle: "alice.morgan",
      email: "alice.morgan@lumen.com",
      ownerUid: BOB_UID,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Bob CANNOT link Alice's handle onto Bob's profile even in a transaction
  await assertFails(
    bobDb.runTransaction(async (tx) => {
      tx.set(bobDb.collection("users").doc(BOB_UID), {
        ...validWorkspace(BOB_UID),
        displayName: "Bob",
        lumenHandle: "alice.morgan",
        lumenEmail: "alice.morgan@lumen.com",
      });
    })
  );

  // Bob CANNOT delete Alice's claim
  await assertFails(bobDb.collection("lumenAddresses").doc("alice.morgan").delete());

  // Spoofed email/handle mismatch is rejected
  await assertFails(
    bobDb.collection("lumenAddresses").doc("bob.handle").set({
      handle: "bob.handle",
      email: "someone.else@lumen.com",
      ownerUid: BOB_UID,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Invalid handle formats (single char, double dots, uppercase) are rejected
  await assertFails(
    bobDb.collection("lumenAddresses").doc("a").set({
      handle: "a",
      email: "a@lumen.com",
      ownerUid: BOB_UID,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("lumenAddresses").doc("bad..dots").set({
      handle: "bad..dots",
      email: "bad..dots@lumen.com",
      ownerUid: BOB_UID,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Alice swaps from "alice.morgan" to "alice.pro" and releases "alice.morgan"
  await assertSucceeds(
    aliceDb.runTransaction(async (tx) => {
      const userRef = aliceDb.collection("users").doc(ALICE_UID);
      const oldRef = aliceDb.collection("lumenAddresses").doc("alice.morgan");
      const newRef = aliceDb.collection("lumenAddresses").doc("alice.pro");
      tx.set(newRef, {
        handle: "alice.pro",
        email: "alice.pro@lumen.com",
        ownerUid: ALICE_UID,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(userRef, {
        lumenHandle: "alice.pro",
        lumenEmail: "alice.pro@lumen.com",
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.delete(oldRef);
    })
  );

  // Now Bob CAN claim the released "alice.morgan" handle atomically with Bob's profile
  await assertSucceeds(
    bobDb.runTransaction(async (tx) => {
      tx.set(bobDb.collection("lumenAddresses").doc("alice.morgan"), {
        handle: "alice.morgan",
        email: "alice.morgan@lumen.com",
        ownerUid: BOB_UID,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(bobDb.collection("users").doc(BOB_UID), {
        ...validWorkspace(BOB_UID),
        displayName: "Bob",
        lumenHandle: "alice.morgan",
        lumenEmail: "alice.morgan@lumen.com",
      });
    })
  );
});

// --- SLIM NODE + PAYLOAD & REVISIONS SUBCOLLECTION TESTS ---
test("SlimNode & Subcollections: validates slim node metadata, /payload/current, and immutable /revisions", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const nodeRef = aliceDb.collection("users").doc(ALICE_UID).collection("nodes").doc("img_1");
  const payloadRef = nodeRef.collection("payload").doc("current");
  const revRef = nodeRef.collection("revisions").doc("rev_1");

  // Batch create workspace + slim node (with preview, no content/history) + /payload/current + /revisions/original
  const batch = aliceDb.batch();
  batch.set(aliceDb.collection("users").doc(ALICE_UID), validWorkspace(ALICE_UID));
  batch.set(nodeRef, {
    kind: "file",
    type: "image",
    name: "Photo.png",
    parent: "root",
    fav: false,
    tags: ["camera"],
    trashed: false,
    opened: 1700000000000,
    preview: { thumb: "data:image/jpeg;base64,ABC" },
    createdAt: FieldValue.serverTimestamp(),
    updatedAt: FieldValue.serverTimestamp(),
  });
  batch.set(payloadRef, {
    content: { dataUrl: "data:image/jpeg;base64,FULL" },
    updatedAt: FieldValue.serverTimestamp(),
  });
  batch.set(revRef, {
    t: 1700000000000,
    kind: "snapshot",
    content: { dataUrl: "data:image/jpeg;base64,SNAP" },
    createdAt: FieldValue.serverTimestamp(),
  });
  await assertSucceeds(batch.commit());

  // Updating slim node metadata & preview succeeds without touching payload
  await assertSucceeds(
    nodeRef.update({
      preview: { thumb: "data:image/jpeg;base64,NEW_THUMB" },
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Unknown payload doc ID other than "current" is denied
  await assertFails(
    nodeRef.collection("payload").doc("other").set({
      content: { dataUrl: "x" },
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Revisions are immutable once created (update denied, delete by owner allowed for purge)
  await assertFails(revRef.update({ t: 1700000009999 }));
  await assertSucceeds(revRef.get());

  // Cross-user access to payload and revisions is denied
  await assertFails(bobDb.doc(payloadRef.path).get());
  await assertFails(bobDb.doc(revRef.path).get());
  await assertFails(bobDb.doc(payloadRef.path).delete());

  // Owner purge cleanup succeeds
  await assertSucceeds(payloadRef.delete());
  await assertSucceeds(revRef.delete());
  await assertSucceeds(nodeRef.delete());
});

// --- IN-APP @lumen.com CROSS-USER DELIVERY TESTS ---
test("Lumen Mail delivery: allows verified cross-user @lumen.com inbox delivery and blocks spoofing or tampering", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Register Alice (alice.mail@lumen.com) and Bob (bob.mail@lumen.com)
  await assertSucceeds(
    aliceDb.runTransaction(async (tx) => {
      tx.set(aliceDb.collection("lumenAddresses").doc("alice.mail"), {
        handle: "alice.mail",
        email: "alice.mail@lumen.com",
        ownerUid: ALICE_UID,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(aliceDb.collection("users").doc(ALICE_UID), {
        ...validWorkspace(ALICE_UID),
        lumenHandle: "alice.mail",
        lumenEmail: "alice.mail@lumen.com",
      });
    })
  );

  await assertSucceeds(
    bobDb.runTransaction(async (tx) => {
      tx.set(bobDb.collection("lumenAddresses").doc("bob.mail"), {
        handle: "bob.mail",
        email: "bob.mail@lumen.com",
        ownerUid: BOB_UID,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(bobDb.collection("users").doc(BOB_UID), {
        ...validWorkspace(BOB_UID),
        displayName: "Bob",
        lumenHandle: "bob.mail",
        lumenEmail: "bob.mail@lumen.com",
      });
    })
  );

  // Alice atomically writes Sent copy + delivers unread message to Bob's inbox
  const sendBatch = aliceDb.batch();
  sendBatch.set(aliceDb.collection("users").doc(ALICE_UID).collection("messages").doc("sent_1"), {
    folder: "sent",
    from: "alice.mail@lumen.com",
    to: "bob.mail@lumen.com",
    subject: "Hello Bob",
    body: "Real in-app message!",
    unread: false,
    sample: false,
    starred: false,
    senderUid: ALICE_UID,
    recipientHandle: "bob.mail",
    sentAtMs: 1700000005000,
    createdAt: FieldValue.serverTimestamp(),
    updatedAt: FieldValue.serverTimestamp(),
  });
  sendBatch.set(aliceDb.collection("users").doc(BOB_UID).collection("messages").doc("inbox_1"), {
    folder: "inbox",
    from: "alice.mail@lumen.com",
    to: "bob.mail@lumen.com",
    subject: "Hello Bob",
    body: "Real in-app message!",
    unread: true,
    sample: false,
    starred: false,
    senderUid: ALICE_UID,
    recipientHandle: "bob.mail",
    sentAtMs: 1700000005000,
    createdAt: FieldValue.serverTimestamp(),
    updatedAt: FieldValue.serverTimestamp(),
  });
  await assertSucceeds(sendBatch.commit());

  // Sender CANNOT read, update, or delete the delivered message inside Bob's inbox
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("messages").doc("inbox_1").get()
  );
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("messages").doc("inbox_1").update({
      subject: "Overwritten",
      updatedAt: FieldValue.serverTimestamp(),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("messages").doc("inbox_1").delete()
  );

  // Spoofing sender 'from' is denied
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("messages").doc("spoof_from").set({
      folder: "inbox",
      from: "ceo@lumen.com",
      to: "bob.mail@lumen.com",
      subject: "Fake",
      body: "Blocked",
      unread: true,
      sample: false,
      starred: false,
      senderUid: ALICE_UID,
      recipientHandle: "bob.mail",
      sentAtMs: 1700000005000,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Injecting into non-inbox folder or with unread:false or sample:true is denied
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("messages").doc("bad_folder").set({
      folder: "sent",
      from: "alice.mail@lumen.com",
      to: "bob.mail@lumen.com",
      subject: "Forged sent",
      body: "Blocked",
      unread: true,
      sample: false,
      senderUid: ALICE_UID,
      recipientHandle: "bob.mail",
      sentAtMs: 1700000005000,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("messages").doc("bad_sample").set({
      folder: "inbox",
      from: "alice.mail@lumen.com",
      to: "bob.mail@lumen.com",
      subject: "Forged sample",
      body: "Blocked",
      unread: true,
      sample: true,
      senderUid: ALICE_UID,
      recipientHandle: "bob.mail",
      sentAtMs: 1700000005000,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Wrong recipientHandle mismatch (targeting Alice's inbox using Bob's handle, or Bob using Alice's handle) fails
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("messages").doc("bad_handle").set({
      folder: "inbox",
      from: "alice.mail@lumen.com",
      to: "alice.mail@lumen.com",
      subject: "Wrong target",
      body: "Blocked",
      unread: true,
      sample: false,
      senderUid: ALICE_UID,
      recipientHandle: "alice.mail",
      sentAtMs: 1700000005000,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Bob CAN read, mark read, star, and trash the delivered message
  const bobInboxDoc = bobDb.collection("users").doc(BOB_UID).collection("messages").doc("inbox_1");
  await assertSucceeds(bobInboxDoc.get());
  await assertSucceeds(
    bobInboxDoc.update({
      unread: false,
      starred: true,
      updatedAt: FieldValue.serverTimestamp(),
    })
  );
  await assertSucceeds(
    bobInboxDoc.update({
      folder: "trash",
      updatedAt: FieldValue.serverTimestamp(),
    })
  );
});

// --- CONTACTS SUBCOLLECTION TESTS ---
test("Contacts: enforces owner-only CRUD, strict field validation, and cross-user isolation", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).set(validWorkspace(ALICE_UID)));

  const aliceContacts = aliceDb.collection("users").doc(ALICE_UID).collection("contacts");
  const johnRef = aliceContacts.doc("contact_john");

  // Unauthenticated caller denied
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("contacts").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("contacts").doc("c_unauth").set({
      name: "John",
      email: "john@lumen.com",
      role: "Eng",
      favorite: false,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Alice creates valid contact
  await assertSucceeds(
    johnRef.set({
      name: "John Miller",
      email: "john@lumen.com",
      role: "Engineering",
      favorite: false,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Alice lists & updates contact
  await assertSucceeds(aliceContacts.get());
  await assertSucceeds(
    johnRef.update({
      email: "john.miller@example.com",
      favorite: true,
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Validation checks: empty name, ghost field, or tampered createdAt rejected
  await assertFails(
    aliceContacts.doc("bad_empty").set({
      name: "",
      email: "x@y.com",
      role: "",
      favorite: false,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );
  await assertFails(
    aliceContacts.doc("bad_ghost").set({
      name: "Ghost",
      email: "g@lumen.com",
      role: "",
      favorite: false,
      admin: true,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );
  await assertFails(
    johnRef.update({
      createdAt: new Date(100000),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Cross-user isolation: Bob cannot list, read, write, or delete Alice's contacts
  const bobViewOfAlice = bobDb.collection("users").doc(ALICE_UID).collection("contacts");
  await assertFails(bobViewOfAlice.get());
  await assertFails(bobViewOfAlice.doc("contact_john").get());
  await assertFails(bobViewOfAlice.doc("contact_john").delete());
  await assertFails(
    bobViewOfAlice.doc("injected").set({
      name: "Injected",
      email: "bob@lumen.com",
      role: "",
      favorite: false,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    })
  );

  // Alice can delete her contact
  await assertSucceeds(johnRef.delete());
});



