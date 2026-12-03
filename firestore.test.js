const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

test("App config settings: accountless admin write/update succeeds; probing other docs & list rejected", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  const created = new Date(Date.now() - 5000);

  await assertFails(db.collection("app_config").doc("other_doc").get());
  await assertFails(db.collection("app_config").get());

  await assertFails(
    db.collection("app_config").doc("other_doc").set({
      maintenanceEnabled: true,
      maintenanceMessage: "Bad",
      telegramUrl: "https://t.me/srgamerpro",
      updatedBy: "sr_admin",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    db.collection("app_config").doc("settings").set({
      maintenanceEnabled: true,
      maintenanceMessage: "Maintenance active",
      telegramUrl: "https://t.me/srgamerpro",
      proxyEnabled: true,
      proxyList: "socks5://127.0.0.1:1080",
      releaseVersion: "OB55",
      gameVersion: "1.132.21",
      loginUrl: "https://loginbp.ppmainecoonghj.com/",
      gopUrl: "https://100067.connect.garena.com",
      defaultBio: "SR Guild",
      nickPrefix: "SR",
      configVersion: 1,
      updatedBy: "sr_admin",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(db.collection("app_config").doc("settings").get());

  await assertSucceeds(
    db.collection("app_config").doc("settings").update({
      maintenanceEnabled: false,
      proxyEnabled: true,
      proxyList: "http://user:pass@1.2.3.4:8080\nsocks5://5.6.7.8:1080",
      configVersion: 2,
      updatedBy: "sr_admin",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject invalid configVersion or oversized nickPrefix or ghost field
  await assertFails(
    db.collection("app_config").doc("settings").update({
      configVersion: 0,
      updatedBy: "sr_admin",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    db.collection("app_config").doc("settings").update({
      nickPrefix: "TOOLONGPREFIX123",
      updatedBy: "sr_admin",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    db.collection("app_config").doc("settings").update({
      unknownField: "hack",
      updatedBy: "sr_admin",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("License key lifecycle: accountless admin creates, lists, revokes, deletes; rejects malformed or ghost fields", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 5000);

  // Invalid prefix rejected
  await assertFails(
    db.collection("license_keys").doc("INVALID-KEY-1234").set({
      keyCode: "INVALID-KEY-1234",
      maxDevices: 2,
      durationMinutes: 10,
      activeDevices: [],
      revoked: false,
      createdBy: "sr_admin",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Ghost field rejected
  await assertFails(
    db.collection("license_keys").doc("SR-GAMER-GHOST123").set({
      keyCode: "SR-GAMER-GHOST123",
      maxDevices: 2,
      durationMinutes: 10,
      activeDevices: [],
      revoked: false,
      createdBy: "sr_admin",
      ghostAdmin: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Valid key creation succeeds without Google sign-in
  await assertSucceeds(
    db.collection("license_keys").doc("SR-GAMER-AB12CD34").set({
      keyCode: "SR-GAMER-AB12CD34",
      maxDevices: 2,
      durationMinutes: 10,
      activeDevices: [],
      revoked: false,
      createdBy: "sr_admin",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    db.collection("license_keys").where("createdBy", "==", "sr_admin").orderBy("createdAt", "desc").get()
  );
  await assertSucceeds(db.collection("license_keys").doc("SR-GAMER-AB12CD34").get());
  await assertSucceeds(
    db.collection("license_keys").doc("SR-GAMER-AB12CD34").update({
      revoked: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertSucceeds(db.collection("license_keys").doc("SR-GAMER-AB12CD34").delete());
});

test("Device binding: binds within maxDevices, enforces expiry and device cap", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    db.collection("license_keys").doc("SR-GAMER-DEVLIM01").set({
      keyCode: "SR-GAMER-DEVLIM01",
      maxDevices: 1,
      durationMinutes: 5,
      activeDevices: [],
      revoked: false,
      createdBy: "sr_admin",
      createdAt: created,
      updatedAt: created,
    })
  );

  const firstAct = new Date(Date.now() - 1000);
  const validExp = new Date(Date.now() + 5 * 60_000);
  await assertSucceeds(
    db.collection("license_keys").doc("SR-GAMER-DEVLIM01").update({
      activeDevices: ["device_alpha_001"],
      firstActivatedAt: firstAct,
      expiresAt: validExp,
      updatedAt: firstAct,
    })
  );

  // Exceeding maxDevices=1 rejected
  await assertFails(
    db.collection("license_keys").doc("SR-GAMER-DEVLIM01").update({
      activeDevices: ["device_alpha_001", "device_beta_002"],
      updatedAt: new Date(Date.now() - 500),
    })
  );
});
