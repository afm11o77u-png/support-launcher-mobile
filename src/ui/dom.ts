export function clear(node: HTMLElement): void {
  node.replaceChildren();
}

export function h<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  props: {
    class?: string;
    text?: string;
    type?: string;
    hidden?: boolean;
    title?: string;
    attrs?: Record<string, string>;
  } = {},
  ...children: (Node | string)[]
): HTMLElementTagNameMap[K] {
  const node = document.createElement(tag);
  if (props.class) node.className = props.class;
  if (props.text != null) node.textContent = props.text;
  if (props.title) node.title = props.title;
  if (props.type && "type" in node) (node as HTMLInputElement).type = props.type;
  if (props.hidden) node.hidden = true;
  if (props.attrs) {
    for (const [key, value] of Object.entries(props.attrs)) node.setAttribute(key, value);
  }
  for (const child of children) node.append(child);
  return node;
}

export function field(label: string, input: HTMLElement): HTMLLabelElement {
  const wrap = h("label", { class: "field" });
  wrap.append(h("span", { text: label }), input);
  return wrap;
}
