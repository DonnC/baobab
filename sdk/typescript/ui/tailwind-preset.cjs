/**
 * Tailwind CSS 3 preset: `presets: [require('@baobab/ui/tailwind-preset.cjs')]`.
 * Every colour reads a token, so opacity modifiers such as bg-brand/10 work and a theme change needs no rebuild.
 */
const token = name => `rgb(var(--bb-${name}) / <alpha-value>)`;
const names = ['background', 'foreground', 'card', 'card-foreground', 'muted', 'muted-foreground', 'accent', 'accent-foreground',
  'border', 'input', 'primary', 'primary-foreground', 'brand', 'brand-foreground', 'brand-muted', 'success', 'warning',
  'warning-muted', 'info', 'info-muted', 'destructive', 'destructive-muted', 'sidebar', 'sidebar-foreground', 'sidebar-accent',
  'sidebar-accent-foreground', 'sidebar-border'];

module.exports = {
  theme: {
    extend: {
      colors: Object.fromEntries(names.map(name => [name, token(name)])),
      fontFamily: { sans: ['var(--bb-font-sans)'], mono: ['var(--bb-font-mono)'] },
      borderRadius: { sm: 'var(--bb-radius-sm)', DEFAULT: 'var(--bb-radius)', md: 'var(--bb-radius)', lg: 'var(--bb-radius-lg)' },
      boxShadow: { sm: 'var(--bb-shadow-sm)', DEFAULT: 'var(--bb-shadow)' }
    }
  }
};
