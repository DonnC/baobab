/** Browser features the tests' simulated page lacks. Tests replace them where what they do matters. */
Element.prototype.scrollIntoView ??= () => undefined;

if (!navigator.clipboard) {
  Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: async () => undefined } });
}

HTMLDialogElement.prototype.showModal ??= function (this: HTMLDialogElement) { this.open = true; };
HTMLDialogElement.prototype.close ??= function (this: HTMLDialogElement, returnValue = '') {
  this.returnValue = returnValue;
  this.open = false;
  this.dispatchEvent(new Event('close'));
};
