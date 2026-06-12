/** @type {import('tailwindcss').Config} */
module.exports = {
  content: [
    './src/**/*.{html,ts}',
    '../../vant-flow/projects/vant-flow/**/*.{html,ts}'
  ],
  theme: {
    extend: {
      colors: {
        bark: '#241a14',
        moss: '#6f8f61',
        clay: '#b2704a',
        parchment: '#f5f0e7'
      },
      boxShadow: {
        glow: '0 24px 60px rgba(36, 26, 20, 0.14)'
      }
    }
  },
  plugins: []
};
