const { describe, it, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");
const {
  initializeTestEnvironment,
  assertSucceeds,
  assertFails,
} = require("@firebase/rules-unit-testing");

const PROJECT_ID = "gen-lang-client-0575266150";
const RULES_PATH = "firestore.rules";

let testEnv;

function validServer(uid, overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    name: "Webflow Beta MCP",
    url: "https://mcp.webflow.com/beta/mcp",
    authMode: "OAUTH_PKCE",
    lastStatus: "AUTH_REQUIRED",
    toolCount: 0,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validAgentMsg(uid, overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    role: "USER",
    text: "Inspect connected MCP servers.",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

describe("MCP Bridge Firestore Security Rules", () => {
  before(async () => {
    const [host, portStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
    testEnv = await initializeTestEnvironment({
      projectId: PROJECT_ID,
      firestore: {
        host,
        port: Number(portStr),
        rules: fs.readFileSync(RULES_PATH, "utf8"),
      },
    });
  });

  after(async () => {
    await testEnv.cleanup();
  });

  beforeEach(async () => {
    await testEnv.clearFirestore();
  });

  it("denies unauthenticated reads and writes across all paths", async () => {
    const unauth = testEnv.unauthenticatedContext().firestore();
    await assertFails(unauth.collection("users/alice/servers").get());
    await assertFails(unauth.doc("users/alice/servers/webflow-beta-mcp").get());
    await assertFails(unauth.doc("users/alice/servers/webflow-beta-mcp").set(validServer("alice")));
    await assertFails(unauth.collection("users/alice/agentMessages").get());
    await assertFails(unauth.doc("users/alice/agentMessages/msg-1").set(validAgentMsg("alice")));
    await assertFails(unauth.doc("other/doc1").get());
  });

  it("allows owner CRUD on servers and blocks secret/extra fields", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    const docRef = aliceDb.doc("users/alice/servers/webflow-beta-mcp");

    await assertSucceeds(docRef.set(validServer("alice")));
    await assertSucceeds(docRef.get());
    await assertSucceeds(aliceDb.collection("users/alice/servers").get());

    // Partial update without mutating createdAt or userId
    await assertSucceeds(
      docRef.update({
        lastStatus: "CONNECTED",
        toolCount: 12,
        protocolVersion: "2025-03-26",
        serverInfoName: "Webflow MCP",
        serverInfoVersion: "1.0.0",
        updatedAt: new Date(Date.now() - 500),
      })
    );

    // Reject injecting secrets / unexpected fields
    await assertFails(
      aliceDb.doc("users/alice/servers/srv-bad-secret").set(
        validServer("alice", { accessToken: "secret-should-fail" })
      )
    );
    await assertFails(
      aliceDb.doc("users/alice/servers/srv-bad-id").set(
        validServer("alice", { id: "srv-bad-id" })
      )
    );

    // Delete succeeds for owner
    await assertSucceeds(docRef.delete());
  });

  it("prevents cross-user access to servers and agentMessages", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    const bobDb = testEnv.authenticatedContext("bob").firestore();

    await assertSucceeds(aliceDb.doc("users/alice/servers/s1").set(validServer("alice")));
    await assertSucceeds(aliceDb.doc("users/alice/agentMessages/m1").set(validAgentMsg("alice")));

    await assertFails(bobDb.doc("users/alice/servers/s1").get());
    await assertFails(bobDb.collection("users/alice/servers").get());
    await assertFails(bobDb.doc("users/alice/servers/s1").update({ name: "Hijacked", updatedAt: new Date(Date.now() - 500) }));
    await assertFails(bobDb.doc("users/alice/servers/s1").delete());
    await assertFails(bobDb.doc("users/alice/servers/s2").set(validServer("bob")));
    await assertFails(bobDb.doc("users/alice/agentMessages/m1").get());
    await assertFails(bobDb.collection("users/alice/agentMessages").get());
    await assertFails(bobDb.doc("users/alice/agentMessages/m2").set(validAgentMsg("alice")));
  });

  it("enforces server schema invariants, enums, bounds, and immutable fields", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();

    // Bad URL scheme
    await assertFails(aliceDb.doc("users/alice/servers/s-ftp").set(validServer("alice", { url: "ftp://example.com" })));
    // Bad authMode enum
    await assertFails(aliceDb.doc("users/alice/servers/s-auth").set(validServer("alice", { authMode: "API_KEY" })));
    // Bad status enum
    await assertFails(aliceDb.doc("users/alice/servers/s-stat").set(validServer("alice", { lastStatus: "ONLINE" })));
    // Oversized name
    await assertFails(aliceDb.doc("users/alice/servers/s-name").set(validServer("alice", { name: "x".repeat(121) })));
    // Negative toolCount
    await assertFails(aliceDb.doc("users/alice/servers/s-cnt").set(validServer("alice", { toolCount: -1 })));
    // Future createdAt
    await assertFails(
      aliceDb.doc("users/alice/servers/s-fut").set(
        validServer("alice", { createdAt: new Date(Date.now() + 60_000) })
      )
    );
    // Invalid doc ID
    await assertFails(aliceDb.doc("users/alice/servers/bad.id$").set(validServer("alice")));

    // Immutable createdAt and userId
    const ref = aliceDb.doc("users/alice/servers/s-imm");
    await assertSucceeds(ref.set(validServer("alice")));
    await assertFails(ref.update({ createdAt: new Date(Date.now() - 2000), updatedAt: new Date(Date.now() - 500) }));
    await assertFails(ref.update({ userId: "bob", updatedAt: new Date(Date.now() - 500) }));
  });

  it("allows owner CRUD on agentMessages and validates role/text bounds", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    const ref = aliceDb.doc("users/alice/agentMessages/msg-1");

    await assertSucceeds(ref.set(validAgentMsg("alice", { role: "ASSISTANT", model: "gemini-4-hydrogen" })));
    await assertSucceeds(ref.get());
    await assertSucceeds(aliceDb.collection("users/alice/agentMessages").get());
    await assertSucceeds(ref.update({ text: "Updated summary", model: "gemini-3.5-flash-lite", updatedAt: new Date(Date.now() - 500) }));

    // Role immutable on update
    await assertFails(ref.update({ role: "USER", updatedAt: new Date(Date.now() - 500) }));
    // Empty text denied
    await assertFails(aliceDb.doc("users/alice/agentMessages/msg-empty").set(validAgentMsg("alice", { text: "" })));
    // Oversized text denied
    await assertFails(aliceDb.doc("users/alice/agentMessages/msg-big").set(validAgentMsg("alice", { text: "a".repeat(16001) })));
    // Invalid role denied
    await assertFails(aliceDb.doc("users/alice/agentMessages/msg-role").set(validAgentMsg("alice", { role: "SYSTEM" })));

    await assertSucceeds(ref.delete());
  });
});
