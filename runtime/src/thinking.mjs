// The ladder of pi thinking levels, lowest first. Shared by the provider projection (which turns a
// model's `thinkingLevelMap` into the flat list the Model/Effort sheet renders) and the models.dev
// metadata overlay (which reads the provider-independent `reasoning_options` effort values). Kept
// in its own module so the overlay can use it without importing the provider catalogue.
export const THINKING_LEVELS = ['minimal', 'low', 'medium', 'high', 'xhigh', 'max'];
