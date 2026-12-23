// SPDX-License-Identifier: Apache-2.0
// A made up protocol which has nothing in common with M-Bus. It keeps the generator general: big endian by default, bit
// fields, signed and floating point numbers, enumerations with constants, nested switches and arrays by length.

[type SampleMessage
    [const    uint 16     magic       0xCAFE                                              ]
    [simple   uint 4      version                                                         ]
    [reserved uint 3      '0x00'                                                          ]
    [simple   bit         urgent                                                          ]
    [implicit uint 16     totalLength 'lengthInBytes'                                     ]
    [simple   SampleKind  kind                                                            ]
    [simple   SampleBody('kind', 'totalLength - 6') body                                  ]
    [optional uint 16     sequence    'urgent'                                            ]
]

[enum uint 8 SampleKind(uint 8 width)
    ['0x01' TEXT        ['1']]
    ['0x02' MEASUREMENT ['4']]
    ['0x03' GROUP       ['0']]
]

[discriminatedType SampleBody(SampleKind kind, uint 16 numBytes)
    [typeSwitch kind
        ['TEXT' *Text
            [implicit uint 8      size 'COUNT(content)'                                   ]
            [array    byte        content count 'size'                                    ]
        ]
        ['MEASUREMENT' *Measurement
            [simple   int 12      offset                                                  ]
            [simple   uint 4      channel                                                 ]
            [simple   float 32    value                                                   ]
            [virtual  bit         negative 'offset < 0'                                   ]
        ]
        ['GROUP' *Group
            [implicit uint 8      size 'COUNT(points)'                                    ]
            [array    SamplePoint points count 'size'                                     ]
        ]
    ]
]

[type SamplePoint
    [simple int 16  x                                                                     ]
    [simple int 16  y                                             byteOrder='LITTLE_ENDIAN']
]
