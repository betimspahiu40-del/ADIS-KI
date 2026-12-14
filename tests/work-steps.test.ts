import { describe, expect, it } from "vitest";
import { stepGroups, type WorkStep } from "../src/renderer/WorkSteps";

describe("work timeline", () => {
  it("places each verified update between related groups of tool receipts", () => {
    const steps: WorkStep[] = [
      { id: "1", label: "Lesen", phase: "finished" },
      { id: "2", label: "Speichern", phase: "finished", note: "Datei gespeichert" },
      { id: "3", label: "Test", phase: "failed", note: "Unbestätigt" },
      { id: "4", label: "Reparatur", phase: "requested" },
    ];
    expect(stepGroups(steps)).toEqual([
      { steps: steps.slice(0,2), note: "Datei gespeichert" },
      { steps: steps.slice(2) },
    ]);
  });
  it("keeps all receipts but suppresses duplicate update text", () => {
    const step: WorkStep = { id: "1", label: "Schreiben", note: "Gespeichert", phase: "finished" };
    const groups = stepGroups([step,{ ...step, id: "2" }]);
    expect(groups.filter(group => group.note)).toHaveLength(1);
    expect(groups.flatMap(group => group.steps)).toHaveLength(2);
    expect(stepGroups([])).toEqual([]);
  });
});
