'use client';

import React from 'react';
import { Plus, Trash2 } from 'lucide-react';

/** One product of a tender as the screens edit it (quantity kept as typed). */
export interface TenderProductRow {
  name: string;
  quantity: string;
  modelNumber: string;
}

/** Product list as the backend returns it (GET/PUT /api/tenders/{id}/products). */
export interface TenderProductsResponse {
  success: boolean;
  saved?: boolean;
  products?: Array<{ name: string; quantity: number | null; modelNumber: string | null }>;
  totalQuantity?: number | null;
  missingModelNumbers?: string[];
  locked?: boolean;
  error?: string;
}

export const emptyProductRow = (): TenderProductRow => ({ name: '', quantity: '', modelNumber: '' });

export function productRowsFromResponse(data: TenderProductsResponse | null | undefined): TenderProductRow[] {
  if (!data?.products?.length) return [];
  return data.products.map(product => ({
    name: product.name || '',
    quantity: product.quantity === null || product.quantity === undefined ? '' : String(product.quantity),
    modelNumber: product.modelNumber || ''
  }));
}

export function productRowsForSave(rows: TenderProductRow[]) {
  return rows.map(row => ({
    name: row.name.trim(),
    quantity: row.quantity.trim() === '' ? null : Number(row.quantity),
    modelNumber: row.modelNumber.trim()
  }));
}

/** Total of the quantities, or null while any quantity is missing or not a whole number. */
export function totalProductQuantity(rows: TenderProductRow[]): number | null {
  if (rows.length === 0) return null;
  let total = 0;
  for (const row of rows) {
    const value = Number(row.quantity);
    if (row.quantity.trim() === '' || !Number.isInteger(value) || value < 1) return null;
    total += value;
  }
  return total;
}

/** The first problem with the list for the user to fix, or null when it can be saved. */
export function validateProductRows(
  rows: TenderProductRow[],
  { requireQuantities, requireModels }: { requireQuantities: boolean; requireModels: boolean }
): string | null {
  if (rows.length === 0) return 'Add at least one product.';
  const seen = new Set<string>();
  for (let index = 0; index < rows.length; index++) {
    const row = rows[index];
    const name = row.name.trim();
    if (!name) return `Product ${index + 1}: enter the product name.`;
    const key = name.toLowerCase().replace(/\s+/g, ' ');
    if (seen.has(key)) return `"${name}" is entered twice. Each product must have a different name.`;
    seen.add(key);
    const quantity = row.quantity.trim();
    if (quantity === '') {
      if (requireQuantities) return `Enter the quantity of "${name}".`;
    } else {
      const value = Number(quantity);
      if (!Number.isFinite(value)) return `The quantity of "${name}" must be a number.`;
      if (!Number.isInteger(value)) return `The quantity of "${name}" must be a whole number.`;
      if (value < 1) return `The quantity of "${name}" must be at least 1.`;
    }
    if (requireModels && !row.modelNumber.trim()) return `Enter the model number of "${name}".`;
  }
  return null;
}

interface Props {
  rows: TenderProductRow[];
  onChange: (rows: TenderProductRow[]) => void;
  /** Show the Model No. column (Tender Executive, before generating documents). */
  showModel: boolean;
  /** Model numbers from the Product Catalogue, offered as suggestions; any other number can be typed. */
  modelSuggestions?: string[];
  disabled?: boolean;
  /** Only model numbers can be changed (a document step is reopened for correction). */
  modelsOnly?: boolean;
  idPrefix: string;
}

const inputStyle: React.CSSProperties = {
  padding: '8px 10px',
  borderRadius: '6px',
  border: '1px solid var(--border-color)',
  background: 'var(--bg-app)',
  color: 'var(--text-primary)',
  fontSize: '12.5px',
  outline: 'none',
  width: '100%'
};

const headerStyle: React.CSSProperties = {
  fontSize: '10px',
  color: 'var(--text-muted)',
  fontWeight: 700,
  textTransform: 'uppercase',
  textAlign: 'left',
  padding: '0 6px 4px 0'
};

/** Table of a tender's products: name and quantity, and the model number when asked for. */
export default function TenderProductsEditor({ rows, onChange, showModel, modelSuggestions = [], disabled = false, modelsOnly = false, idPrefix }: Props) {
  const listDisabled = disabled || modelsOnly;
  const datalistId = `${idPrefix}-model-suggestions`;
  const update = (index: number, field: keyof TenderProductRow, value: string) => {
    onChange(rows.map((row, i) => (i === index ? { ...row, [field]: value } : row)));
  };
  const remove = (index: number) => onChange(rows.filter((_, i) => i !== index));
  const add = () => onChange([...rows, emptyProductRow()]);
  const total = totalProductQuantity(rows);

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
      <table style={{ width: '100%', borderCollapse: 'collapse' }}>
        <thead>
          <tr>
            <th style={{ ...headerStyle, width: '32px' }}>#</th>
            <th style={headerStyle}>Product</th>
            <th style={{ ...headerStyle, width: '110px' }}>Quantity</th>
            {showModel && <th style={{ ...headerStyle, width: '200px' }}>Model No.</th>}
            <th style={{ ...headerStyle, width: '36px' }} aria-label="Remove" />
          </tr>
        </thead>
        <tbody>
          {rows.map((row, index) => (
            <tr key={index}>
              <td style={{ fontSize: '12px', color: 'var(--text-muted)', padding: '4px 6px 4px 0' }}>{index + 1}</td>
              <td style={{ padding: '4px 6px 4px 0' }}>
                <input
                  id={`${idPrefix}-name-${index}`}
                  type="text"
                  placeholder="e.g. Deep Freezer"
                  value={row.name}
                  maxLength={500}
                  disabled={listDisabled}
                  onChange={e => update(index, 'name', e.target.value)}
                  style={inputStyle}
                />
              </td>
              <td style={{ padding: '4px 6px 4px 0' }}>
                <input
                  id={`${idPrefix}-qty-${index}`}
                  type="number"
                  min={1}
                  step={1}
                  placeholder="Qty"
                  value={row.quantity}
                  disabled={listDisabled}
                  onChange={e => update(index, 'quantity', e.target.value)}
                  style={inputStyle}
                />
              </td>
              {showModel && (
                <td style={{ padding: '4px 6px 4px 0' }}>
                  <input
                    id={`${idPrefix}-model-${index}`}
                    type="text"
                    placeholder="e.g. MDFU-19"
                    list={datalistId}
                    value={row.modelNumber}
                    maxLength={128}
                    disabled={disabled}
                    onChange={e => update(index, 'modelNumber', e.target.value)}
                    style={{ ...inputStyle, borderColor: row.modelNumber.trim() ? 'var(--border-color)' : 'rgba(245, 158, 11, 0.6)' }}
                  />
                </td>
              )}
              <td style={{ padding: '4px 0' }}>
                <button
                  type="button"
                  title="Remove this product"
                  disabled={listDisabled || rows.length <= 1}
                  onClick={() => remove(index)}
                  style={{
                    background: 'transparent',
                    border: 'none',
                    color: rows.length <= 1 ? 'var(--text-muted)' : '#ef4444',
                    cursor: listDisabled || rows.length <= 1 ? 'not-allowed' : 'pointer',
                    opacity: rows.length <= 1 ? 0.4 : 1,
                    padding: '4px'
                  }}
                >
                  <Trash2 size={15} />
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      {showModel && modelSuggestions.length > 0 && (
        <datalist id={datalistId}>
          {modelSuggestions.map(model => <option key={model} value={model} />)}
        </datalist>
      )}
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: '12px', flexWrap: 'wrap' }}>
        <button
          type="button"
          className="btn btn-secondary"
          disabled={listDisabled}
          onClick={add}
          style={{ display: 'inline-flex', alignItems: 'center', gap: '6px', fontSize: '12px', padding: '6px 12px' }}
        >
          <Plus size={14} /> Add product
        </button>
        <span style={{ fontSize: '12px', color: 'var(--text-secondary)' }}>
          Total quantity: <strong style={{ color: 'var(--text-primary)' }}>{total ?? '-'}</strong>
        </span>
      </div>
    </div>
  );
}
