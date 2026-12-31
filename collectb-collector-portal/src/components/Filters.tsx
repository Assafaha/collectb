import { useEffect, type FormEvent, type ReactNode, type RefObject } from "react";
import styles from "./Filters.module.css";

/** A row of labelled controls that narrow a list; it wraps on narrow screens. */
export function FilterBar({ children }: { children: ReactNode }) {
  return <div className={styles.bar}>{children}</div>;
}

/** A search the server answers, so it is asked for when the visitor says so and not on every letter. */
export function SearchBox({
  label,
  value,
  onSearch,
  inputRef,
}: {
  label: string;
  value: string;
  onSearch: (text: string) => void;
  /** Lets the page take text that is typed but not submitted along with another filter change. */
  inputRef: RefObject<HTMLInputElement | null>;
}) {
  // the address may change under the box, which stays mounted so it keeps the focus
  useEffect(() => {
    if (inputRef.current) inputRef.current.value = value;
  }, [inputRef, value]);

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    onSearch(String(new FormData(event.currentTarget).get("q")).trim());
  }

  return (
    <form role="search" onSubmit={submit}>
      <label htmlFor="filter-search">{label}</label>
      <div className={styles.row}>
        <input
          ref={inputRef}
          id="filter-search"
          name="q"
          type="search"
          defaultValue={value}
          maxLength={100}
          // emptying the box, by its own cross or by hand, ends the search without a second step
          onChange={(event) => value && !event.target.value && onSearch("")}
        />
        <button type="submit" className="button">
          Search
        </button>
      </div>
    </form>
  );
}
