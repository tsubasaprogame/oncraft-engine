import { describe, expect, it } from 'vitest'
import { GRID_MARGIN, gridRowHeight } from './useWorkspaceSize'
import { GRID_ROWS } from './schema'

describe('gridRowHeight', () => {
  it('reserves every inter-row margin inside the measured workspace', () => {
    const rowHeight = gridRowHeight(800)
    expect(rowHeight).toBe(46.25)
    expect(GRID_ROWS * rowHeight + (GRID_ROWS - 1) * GRID_MARGIN).toBe(800)
  })
})
