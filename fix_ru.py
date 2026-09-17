#!/usr/bin/env python3
import sys

filepath = sys.argv[1]

# Read as CP1251 (the current encoding)
with open(filepath, 'r', encoding='cp1251') as f:
    text = f.read()

lines = text.split('\n')
new_lines = []

# The correct UTF-8 encoded strings
unavailable = 'cli.blueprints_unavailable=' + '\u0420\u0435\u0435\u0441\u0442\u0440 blueprint-\u043e\u0432 \u043d\u0435\u0434\u043e\u0441\u0442\u0443\u043f\u0435\u043d'
empty = 'cli.blueprints_empty=' + 'Blueprint-\u044b \u043d\u0435 \u0437\u0430\u0433\u0440\u0443\u0436\u0435\u043d\u044b'
title = 'cli.blueprints_title=' + '\u0417\u0430\u0433\u0440\u0443\u0436\u0435\u043d\u043e blueprint-\u043e\u0432: {0}'

for line in lines:
    if line.startswith('cli.blueprints_unavailable='):
        new_lines.append(unavailable)
    elif line.startswith('cli.blueprints_empty='):
        new_lines.append(empty)
    elif line.startswith('cli.blueprints_title='):
        new_lines.append(title)
    else:
        new_lines.append(line)

# Write as UTF-8 without BOM
with open(filepath, 'w', encoding='utf-8', newline='') as f:
    f.write('\n'.join(new_lines))

print('Done')
