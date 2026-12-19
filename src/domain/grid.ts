export const GRID_LIMITS = {
  schema: 2,
  defaultRows: 20,
  defaultColumns: 8,
  minRows: 1,
  minColumns: 1,
  maxRows: 200,
  maxColumns: 40,
  defaultColumnWidth: 100,
  defaultRowHeight: 24,
  minColumnWidth: 32,
  maxColumnWidth: 800,
  minRowHeight: 20,
  maxRowHeight: 600,
} as const;

export interface NoteGrid {
  schemaVersion: number;
  rowCount: number;
  columnCount: number;
  columnWidths: number[];
  rowHeights: number[];
  cells: string[];
  updatedAt?: string;
  extras?: Record<string, unknown>;
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

export function clampCol(width: number): number {
  if (!Number.isFinite(width) || width <= 0) return GRID_LIMITS.defaultColumnWidth;
  return clamp(width, GRID_LIMITS.minColumnWidth, GRID_LIMITS.maxColumnWidth);
}

export function clampRow(height: number): number {
  if (!Number.isFinite(height) || height <= 0) return GRID_LIMITS.defaultRowHeight;
  return clamp(height, GRID_LIMITS.minRowHeight, GRID_LIMITS.maxRowHeight);
}

function clampCount(value: number, min: number, max: number, fallback: number): number {
  if (!Number.isFinite(value) || value <= 0) return fallback;
  return clamp(Math.floor(value), min, max);
}

export function emptyGrid(rows = 8, columns = 4, updatedAt?: string): NoteGrid {
  return ensureSize({
    schemaVersion: GRID_LIMITS.schema,
    rowCount: rows,
    columnCount: columns,
    columnWidths: [],
    rowHeights: [],
    cells: [],
    updatedAt,
  });
}

export function ensureSize(grid: NoteGrid): NoteGrid {
  const rowCount = clampCount(grid.rowCount, GRID_LIMITS.minRows, GRID_LIMITS.maxRows, GRID_LIMITS.defaultRows);
  const columnCount = clampCount(
    grid.columnCount,
    GRID_LIMITS.minColumns,
    GRID_LIMITS.maxColumns,
    GRID_LIMITS.defaultColumns,
  );
  const columnWidths = [...(grid.columnWidths ?? [])];
  const rowHeights = [...(grid.rowHeights ?? [])];
  const cells = [...(grid.cells ?? [])].map((cell) => cell ?? "");
  while (columnWidths.length < columnCount) columnWidths.push(GRID_LIMITS.defaultColumnWidth);
  columnWidths.length = columnCount;
  while (rowHeights.length < rowCount) rowHeights.push(GRID_LIMITS.defaultRowHeight);
  rowHeights.length = rowCount;
  const count = rowCount * columnCount;
  while (cells.length < count) cells.push("");
  cells.length = count;
  for (let i = 0; i < columnWidths.length; i++) columnWidths[i] = clampCol(columnWidths[i]);
  for (let i = 0; i < rowHeights.length; i++) rowHeights[i] = clampRow(rowHeights[i]);
  return {
    ...grid,
    schemaVersion: grid.schemaVersion || GRID_LIMITS.schema,
    rowCount,
    columnCount,
    columnWidths,
    rowHeights,
    cells,
  };
}

export function cellIndex(grid: NoteGrid, row: number, col: number): number {
  return row * grid.columnCount + col;
}

export function getCell(grid: NoteGrid, row: number, col: number): string {
  const sized = ensureSize(grid);
  if (row < 0 || col < 0 || row >= sized.rowCount || col >= sized.columnCount) return "";
  return sized.cells[cellIndex(sized, row, col)] ?? "";
}

export function setCell(grid: NoteGrid, row: number, col: number, text: string, updatedAt?: string): NoteGrid {
  const sized = ensureSize(grid);
  if (row < 0 || col < 0 || row >= sized.rowCount || col >= sized.columnCount) return sized;
  const cells = [...sized.cells];
  cells[cellIndex(sized, row, col)] = text ?? "";
  return { ...sized, cells, updatedAt: updatedAt ?? sized.updatedAt };
}

export function insertRow(grid: NoteGrid, at: number, updatedAt?: string): NoteGrid {
  const sized = ensureSize(grid);
  if (sized.rowCount >= GRID_LIMITS.maxRows) return sized;
  const index = clamp(Math.floor(at), 0, sized.rowCount);
  const cells = [...sized.cells];
  cells.splice(index * sized.columnCount, 0, ...Array.from({ length: sized.columnCount }, () => ""));
  const rowHeights = [...sized.rowHeights];
  rowHeights.splice(index, 0, GRID_LIMITS.defaultRowHeight);
  return ensureSize({
    ...sized,
    rowCount: sized.rowCount + 1,
    cells,
    rowHeights,
    updatedAt: updatedAt ?? sized.updatedAt,
  });
}

export function deleteRow(grid: NoteGrid, at: number, updatedAt?: string): NoteGrid {
  const sized = ensureSize(grid);
  if (sized.rowCount <= GRID_LIMITS.minRows || at < 0 || at >= sized.rowCount) return sized;
  const cells = [...sized.cells];
  cells.splice(at * sized.columnCount, sized.columnCount);
  const rowHeights = [...sized.rowHeights];
  rowHeights.splice(at, 1);
  return ensureSize({
    ...sized,
    rowCount: sized.rowCount - 1,
    cells,
    rowHeights,
    updatedAt: updatedAt ?? sized.updatedAt,
  });
}

export function insertColumn(grid: NoteGrid, at: number, updatedAt?: string): NoteGrid {
  const sized = ensureSize(grid);
  if (sized.columnCount >= GRID_LIMITS.maxColumns) return sized;
  const index = clamp(Math.floor(at), 0, sized.columnCount);
  const cols = sized.columnCount;
  const cells = [...sized.cells];
  for (let row = sized.rowCount - 1; row >= 0; row--) cells.splice(row * cols + index, 0, "");
  const columnWidths = [...sized.columnWidths];
  columnWidths.splice(index, 0, GRID_LIMITS.defaultColumnWidth);
  return ensureSize({
    ...sized,
    columnCount: sized.columnCount + 1,
    cells,
    columnWidths,
    updatedAt: updatedAt ?? sized.updatedAt,
  });
}

export function deleteColumn(grid: NoteGrid, at: number, updatedAt?: string): NoteGrid {
  const sized = ensureSize(grid);
  if (sized.columnCount <= GRID_LIMITS.minColumns || at < 0 || at >= sized.columnCount) return sized;
  const cols = sized.columnCount;
  const cells = [...sized.cells];
  for (let row = sized.rowCount - 1; row >= 0; row--) cells.splice(row * cols + at, 1);
  const columnWidths = [...sized.columnWidths];
  columnWidths.splice(at, 1);
  return ensureSize({
    ...sized,
    columnCount: sized.columnCount - 1,
    cells,
    columnWidths,
    updatedAt: updatedAt ?? sized.updatedAt,
  });
}

export function columnHeader(index: number): string {
  if (index < 0) return "";
  let label = "";
  let n = index + 1;
  while (n > 0) {
    n--;
    label = String.fromCharCode(65 + (n % 26)) + label;
    n = Math.floor(n / 26);
  }
  return label;
}

export function isGridEmpty(grid: NoteGrid | undefined): boolean {
  if (!grid) return true;
  return grid.cells.length === 0 || grid.cells.every((cell) => !cell);
}
