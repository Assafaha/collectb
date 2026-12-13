import { provideGlobalGridOptions, themeQuartz } from 'ag-grid-community';

/**
 * Single shared AG Grid theme (v36 Theming API) for the whole app. Its colors are the CSS variables of
 * styles.scss, so grids follow the light/dark switch by themselves. Deliberately does NOT import the legacy
 * ag-grid.css/ag-theme-quartz.css files or use the `ag-theme-quartz` CSS class - mixing the Theming API with
 * the legacy CSS themes triggers AG Grid error #239.
 */
export const agGridTheme = themeQuartz.withParams({
  browserColorScheme: 'inherit',
  accentColor: 'var(--cb-accent)',
  backgroundColor: 'var(--cb-bg-elevated)',
  foregroundColor: 'var(--cb-text)',
  chromeBackgroundColor: 'var(--cb-surface)',
  headerBackgroundColor: 'var(--cb-surface)',
  headerTextColor: 'var(--cb-text-muted)',
  headerFontWeight: 600,
  borderColor: 'var(--cb-border)',
  rowHoverColor: 'var(--cb-row-hover)',
  selectedRowBackgroundColor: 'var(--cb-row-selected)',
  oddRowBackgroundColor: 'var(--cb-row-odd)',
  wrapperBorderRadius: 10,
  borderRadius: 6,
  fontFamily: ['Inter', '-apple-system', 'Segoe UI', 'Roboto', 'sans-serif'],
  fontSize: 13.5,
  spacing: 8,
});

let registered = false;

/**
 * Registers {@link agGridTheme} as the default for every AG Grid instance via
 * {@code provideGlobalGridOptions}. Deliberately called from each lazy-loaded grid feature
 * component (not from the eagerly-loaded app.config.ts) so importing `ag-grid-community`'s
 * Theming API stays out of the main initial bundle - keeps it inside the same lazy chunks that
 * already depend on `ag-grid-community` for `ModuleRegistry`/`ColDef`. Idempotent/cheap to call
 * more than once (each lazy chunk that uses a grid calls it), only registers once.
 */
export function registerAgGridTheme(): void {
  if (registered) {
    return;
  }
  registered = true;
  provideGlobalGridOptions({ theme: agGridTheme });
}
