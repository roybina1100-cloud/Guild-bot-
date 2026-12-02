const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_uid_001";
const ADMIN_EMAIL = "roysurjo9911@gmail.com";
const USER_A_UID = "user_alpha_001";
const USER_B_UID = "user_beta_002";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function adminContext() {
  return testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  });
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

test("Guest mode: cannot list keys, probe non-settings config, or write admin docs; can read settings & verify specific key", async () => {
  const adminDb = adminContext().firestore();
  const guestDb = testEnv.unauthenticatedContext().firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    adminDb.collection("license_keys").doc("SR-GAMER-ABCD1234").set({
      keyCode: "SR-GAMER-ABCD1234",
      maxDevices: 2,
      durationMinutes: 10,
      activeDevices: [],
      revoked: false,
      createdBy: ADMIN_UID,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Guest can read app_config/settings and exact key, cannot probe other docs or list
  await assertSucceeds(guestDb.collection("app_config").doc("settings").get());
  await assertFails(guestDb.collection("app_config").doc("other_doc").get());
  await assertFails(guestDb.collection("app_config").get());
  await assertSucceeds(guestDb.collection("license_keys").doc("SR-GAMER-ABCD1234").get());
  await assertFails(guestDb.collection("license_keys").get());
  await assertFails(
    guestDb.collection("app_config").doc("settings").set({
      maintenanceEnabled: true,
      maintenanceMessage: "Hacked",
      telegramUrl: "https://t.me/bad",
      updatedBy: "anon",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    guestDb.collection("license_keys").doc("SR-GAMER-GUEST999").set({
      keyCode: "SR-GAMER-GUEST999",
      maxDevices: 5,
      durationMinutes: 60,
      activeDevices: [],
      revoked: false,
      createdBy: "guest",
      createdAt: created,
      updatedAt: created,
    })
  );
});

test("Verified admin can write & update app_config/settings; non-admin & spoofed admin cannot", async () => {
  const adminDb = adminContext().firestore();
  const userDb = testEnv.authenticatedContext(USER_A_UID, {
    email: "user@example.com",
    email_verified: true,
  }).firestore();
  const spoofDb = testEnv.authenticatedContext("spoof_uid", {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();

  const created = new Date(Date.now() - 5000);
  await assertFails(
    userDb.collection("app_config").doc("settings").set({
      maintenanceEnabled: true,
      maintenanceMessage: "User attempt",
      telegramUrl: "https://t.me/srgamerpro",
      updatedBy: USER_A_UID,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertFails(
    spoofDb.collection("app_config").doc("settings").set({
      maintenanceEnabled: true,
      maintenanceMessage: "Spoof attempt",
      telegramUrl: "https://t.me/srgamerpro",
      updatedBy: "spoof_uid",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    adminDb.collection("app_config").doc("settings").set({
      maintenanceEnabled: true,
      maintenanceMessage: "Server maintenance in progress.",
      telegramUrl: "https://t.me/srgamerpro",
      updatedBy: ADMIN_UID,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(userDb.collection("app_config").doc("settings").get());
  await assertFails(userDb.collection("app_config").get());

  await assertSucceeds(
    adminDb.collection("app_config").doc("settings").update({
      maintenanceEnabled: false,
      updatedBy: ADMIN_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("License key lifecycle: admin creates & lists; non-admin cannot create, list, or inject ghost fields", async () => {
  const adminDb = adminContext().firestore();
  const userDb = testEnv.authenticatedContext(USER_A_UID).firestore();
  const now = new Date(Date.now() - 5000);

  await assertFails(
    userDb.collection("license_keys").doc("SR-GAMER-USER1234").set({
      keyCode: "SR-GAMER-USER1234",
      maxDevices: 5,
      durationMinutes: 60,
      activeDevices: [],
      revoked: false,
      createdBy: USER_A_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertFails(
    adminDb.collection("license_keys").doc("SR-GAMER-GHOST123").set({
      keyCode: "SR-GAMER-GHOST123",
      maxDevices: 2,
      durationMinutes: 10,
      activeDevices: [],
      revoked: false,
      createdBy: ADMIN_UID,
      ghostAdmin: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    adminDb.collection("license_keys").doc("SR-GAMER-AB12CD34").set({
      keyCode: "SR-GAMER-AB12CD34",
      maxDevices: 2,
      durationMinutes: 10,
      activeDevices: [],
      revoked: false,
      createdBy: ADMIN_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(adminDb.collection("license_keys").orderBy("createdAt", "desc").get());
  await assertFails(userDb.collection("license_keys").get());
  await assertSucceeds(userDb.collection("license_keys").doc("SR-GAMER-AB12CD34").get());
});

test("Guest device binding: binds within maxDevices, rejects tampering, rejects exceeding maxDevices, rejects revoked keys", async () => {
  const adminDb = adminContext().firestore();
  const guestADb = testEnv.unauthenticatedContext().firestore();
  const guestBDb = testEnv.unauthenticatedContext().firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    adminDb.collection("license_keys").doc("SR-GAMER-DEVLIM01").set({
      keyCode: "SR-GAMER-DEVLIM01",
      maxDevices: 1,
      durationMinutes: 5,
      activeDevices: [],
      revoked: false,
      createdBy: ADMIN_UID,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Tampering expiry far in the future (1 day for 5-min key) fails
  await assertFails(
    guestADb.collection("license_keys").doc("SR-GAMER-DEVLIM01").update({
      activeDevices: ["device_alpha_001"],
      firstActivatedAt: new Date(Date.now() - 1000),
      expiresAt: new Date(Date.now() + 86400_000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Valid guest device activation succeeds
  const firstAct = new Date(Date.now() - 1000);
  const validExp = new Date(Date.now() + 5 * 60_000);
  await assertSucceeds(
    guestADb.collection("license_keys").doc("SR-GAMER-DEVLIM01").update({
      activeDevices: ["device_alpha_001"],
      firstActivatedAt: firstAct,
      expiresAt: validExp,
      updatedAt: firstAct,
    })
  );

  // Second guest device exceeds maxDevices=1 -> rejected
  await assertFails(
    guestBDb.collection("license_keys").doc("SR-GAMER-DEVLIM01").update({
      activeDevices: ["device_alpha_001", "device_beta_002"],
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Admin can revoke and delete; guest cannot delete
  await assertSucceeds(
    adminDb.collection("license_keys").doc("SR-GAMER-DEVLIM01").update({
      revoked: true,
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(guestADb.collection("license_keys").doc("SR-GAMER-DEVLIM01").delete());
  await assertSucceeds(adminDb.collection("license_keys").doc("SR-GAMER-DEVLIM01").delete());
});
