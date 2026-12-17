import { describe, expect, it } from "vitest";
import {
  createDefaultProject,
  parseProject,
  serializeProject,
} from "../src/io";
import { importSequentialJava } from "../src/io/javaImport";
import { generateSequentialCommandCode } from "../src/lib/codegen";
import { buildRoutine } from "../src/lib/codegen/routine";
import { setAlliance } from "../src/model/commands";
import { mirrorProject } from "../src/model/mirror";
import { DEFAULT_ROBOT, fixtures, loadProject } from "./support/fixtures";

const doc = setAlliance("blue")(
  loadProject(fixtures.find((f) => f.name === "actions-biobuzz")!.text),
);
const exportOf = (d: typeof doc) =>
  generateSequentialCommandCode(d.startPoint, d.lines, "Auto", d.sequence, {
    actions: d.actions,
    hardware: d.hardware,
    alliance: d.alliance,
  });

describe("per-auto alliance", () => {
  it("is written as the alliance field and read back from Java", () => {
    const src = exportOf(doc);
    expect(src).toContain('private final String alliance = "blue";');
    const result = importSequentialJava(
      src,
      createDefaultProject(DEFAULT_ROBOT, "decode.webp"),
    );
    expect(result.ok && result.doc.alliance).toBe("blue");
    expect(result.ok && result.doc.hardware?.fields).not.toContain("alliance");
    expect(result.ok && result.warnings).toEqual([]);
  });

  it("rides in the saved project and the robot routine", () => {
    const loaded = parseProject(serializeProject(doc), DEFAULT_ROBOT);
    expect(loaded.ok && loaded.doc.alliance).toBe("blue");
    expect(buildRoutine(doc, "a").alliance).toBe("blue");
    expect(setAlliance(undefined)(doc).alliance).toBeUndefined();
  });

  it("changes side when the copy lands on the other alliance's half", () => {
    expect(mirrorProject(doc, "both").alliance).toBeUndefined();
    expect(mirrorProject(doc, "leftRight").alliance).toBeUndefined();
    expect(mirrorProject(doc, "upDown").alliance).toBe("blue");
    expect(mirrorProject(setAlliance(undefined)(doc), "both").alliance).toBe(
      "blue",
    );
    expect(
      mirrorProject(setAlliance(undefined)(doc), "upDown").alliance,
    ).toBeUndefined();
  });
});
