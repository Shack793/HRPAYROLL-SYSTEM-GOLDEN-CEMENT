// Mill log types and the readings laid out in the groups of the paper log sheet, shared by the mill log screens.
export const MILL_LOG = "/api/v1/operations/mill-log";

export type MillLogProduct = { id: string; code: string; name: string };

export type Reading =
  | "clinkerPct" | "gypsumPct" | "limestonePct" | "additivePct"
  | "clinkerFeed" | "gypsumFeed" | "limestoneFeed" | "additiveFeed"
  | "inletTemp" | "outletTemp" | "outletBearingTemp" | "deBearingTemp" | "ndeBearingTemp" | "cementTemp"
  | "separatorRpm" | "vibration" | "motorCurrent" | "powerKw" | "diffPressure" | "airflow" | "bagFilterDp"
  | "blaine" | "residue45" | "millOutput" | "rejectRate";

export type MillLogEntry = Record<Reading, string> & {
  id: string; logDate: string; hour: number; itemId: string; product: string; totalFeed: string;
  observations: string | null; operatorInitials: string; supervisorInitials: string | null;
  enteredName: string; enteredAt: string; correctedName: string | null; correctedAt: string | null; correctionReason: string | null;
};

export type MillLogPage = { from: string; to: string; entries: MillLogEntry[]; missingHours: number[] };

export type MillLogInput = Partial<Record<Reading, string>> & {
  logDate?: string; hour?: number; itemId: string; observations?: string; operatorInitials?: string; supervisorInitials?: string; correctionReason?: string;
};

export type ReadingField = { key: Reading; label: string; unit: string; min: number; max: number; places: number };

const f = (key: Reading, label: string, unit: string, max: number, places: number): ReadingField => ({ key, label, unit, min: 0, max, places });

export const GROUPS: { title: string; fields: ReadingField[] }[] = [
  { title: "Mix", fields: [f("clinkerPct", "Clinker", "%", 100, 2), f("gypsumPct", "Gypsum", "%", 100, 2), f("limestonePct", "Limestone", "%", 100, 2), f("additivePct", "Additive", "%", 100, 2)] },
  { title: "Feed rates", fields: [f("clinkerFeed", "Clinker feed", "t/h", 1000, 2), f("gypsumFeed", "Gypsum feed", "t/h", 1000, 2), f("limestoneFeed", "Limestone feed", "t/h", 1000, 2), f("additiveFeed", "Additive feed", "t/h", 1000, 2)] },
  { title: "Temperatures", fields: [
    f("inletTemp", "Mill inlet", "°C", 400, 1), f("outletTemp", "Mill outlet", "°C", 400, 1), f("outletBearingTemp", "Mill outlet bearing", "°C", 200, 1),
    f("deBearingTemp", "Drive-end bearing", "°C", 200, 1), f("ndeBearingTemp", "Non-drive-end bearing", "°C", 200, 1), f("cementTemp", "Cement", "°C", 300, 1),
  ] },
  { title: "Mill drive and air", fields: [
    f("separatorRpm", "Separator speed", "rpm", 5000, 1), f("vibration", "Mill vibration", "mm/s", 100, 2), f("motorCurrent", "Mill motor current", "A", 10000, 1),
    f("powerKw", "Mill power", "kW", 50000, 1), f("diffPressure", "Mill differential pressure", "mbar", 1000, 1), f("airflow", "Mill airflow", "m³/h", 2000000, 0),
    f("bagFilterDp", "Bag filter DP", "mbar", 500, 1),
  ] },
  { title: "Fineness and output", fields: [f("blaine", "Blaine", "cm²/g", 10000, 0), f("residue45", "45 µm sieve residue", "%", 100, 2), f("millOutput", "Mill output", "t/h", 1000, 2), f("rejectRate", "Reject/return rate", "t/h", 4000, 2)] },
];

export const FIELDS: ReadingField[] = GROUPS.flatMap((g) => g.fields);

export function hourText(hour: number): string {
  return `${String(hour).padStart(2, "0")}:00`;
}

export function trimmed(v: string | number | null | undefined): string {
  if (v === null || v === undefined || v === "") return "—";
  const n = Number(v);
  return Number.isFinite(n) ? n.toLocaleString("en-GB", { maximumFractionDigits: 2 }) : String(v);
}

export function correctable(entry: Pick<MillLogEntry, "enteredAt">, now = Date.now()): boolean {
  return now - Date.parse(entry.enteredAt) < 24 * 3_600_000;
}
