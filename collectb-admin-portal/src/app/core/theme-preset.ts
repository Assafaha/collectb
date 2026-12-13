import { definePreset } from '@primeuix/themes';
import Aura from '@primeuix/themes/aura';

/*
 * Aura with darker shades on the light side only: its light 500s put white button text near 2.5:1.
 * The dark side of every light-dark() pair is Aura's own value.
 */
const button = (hue: string) => ({
  background: `light-dark({${hue}.700}, {${hue}.400})`,
  hoverBackground: `light-dark({${hue}.800}, {${hue}.300})`,
  activeBackground: `light-dark({${hue}.900}, {${hue}.200})`,
  borderColor: `light-dark({${hue}.700}, {${hue}.400})`,
  hoverBorderColor: `light-dark({${hue}.800}, {${hue}.300})`,
  activeBorderColor: `light-dark({${hue}.900}, {${hue}.200})`,
});

export const collectbPreset = definePreset(Aura, {
  semantic: {
    primary: {
      color: 'light-dark({primary.700}, {primary.400})',
      hoverColor: 'light-dark({primary.800}, {primary.300})',
      activeColor: 'light-dark({primary.900}, {primary.200})',
    },
  },
  components: {
    button: { root: { success: button('green'), warn: button('orange'), danger: button('red') } },
    message: {
      success: { color: 'light-dark({green.800}, {green.500})' },
      warn: { color: 'light-dark({yellow.800}, {yellow.500})' },
      error: { color: 'light-dark({red.700}, {red.500})' },
    },
  },
});
