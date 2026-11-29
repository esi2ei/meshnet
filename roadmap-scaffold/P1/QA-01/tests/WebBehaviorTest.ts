/** Dependency-free browser behavior checks; invoke from a DOM test runner with real browser APIs. */
export type CapabilityState = "unknown" | "v6-only" | "v7-ready" | "expired";
export interface WebDeliveryModel { total: number; delivered: number; state: "partial" | "complete" | "cancelled" }
export function deliveryLabel(model: WebDeliveryModel): string {
  if (!Number.isInteger(model.total) || !Number.isInteger(model.delivered) || model.total < 0 || model.delivered < 0 || model.delivered > model.total) throw new Error("invalid delivery model");
  if (model.state === "complete" && model.delivered !== model.total) throw new Error("cannot show complete before every snapshot recipient is delivered");
  if (model.state === "cancelled") return "Cancelled; not reported as delivered";
  return model.state === "complete" ? "Delivered to all recorded recipients" : `Delivered to ${model.delivered} of ${model.total} recorded recipients`;
}
export function canEnableReliableSend(states: CapabilityState[]): boolean { return states.length > 0 && states.every(s => s === "v7-ready"); }
