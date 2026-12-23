// SPDX-License-Identifier: Apache-2.0

// IO-Link (SDCI, IEC 61131-9) from the data link layer up to parameters and events.
//
// Nothing on the wire tells how long a message is. Both sides know it from the state of the device and its direct
// parameters, therefore the lengths are arguments.

///////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// M-sequences
///////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

[enum uint 2 IOLinkChannel
    ['0x0' PROCESS  ]
    ['0x1' PAGE     ]
    ['0x2' DIAGNOSIS]
    ['0x3' ISDU     ]
]

// The variants (TYPE_1_1, TYPE_1_V, TYPE_2_5 ...) differ in lengths only and look the same on the wire.
[enum uint 2 IOLinkMSequenceType
    ['0x0' TYPE_0]
    ['0x1' TYPE_1]
    ['0x2' TYPE_2]
]

// MC octet
[type IOLinkMSequenceControl
    [simple bit           read                                                            ]
    [simple IOLinkChannel channel                                                         ]
    // Address within the page or the event memory, flow control in case of the ISDU channel
    [simple uint 5        address                                                         ]
]

// Sent by the master: MC, CKT, process data, on-request data. The latter is sent by the device if it is a read access.
[type IOLinkMasterMessage(uint 8 processDataLength, uint 8 onRequestDataLength)
    [simple   IOLinkMSequenceControl control                                              ]
    [simple   IOLinkMSequenceType    sequenceType                                         ]
    [implicit uint 6      parity         'STATIC_CALL("masterChecksum", sequenceType, STATIC_CALL("xor", control), STATIC_CALL("xor", processData, onRequestData))']
    [array    byte        processData    count 'processDataLength'                        ]
    [array    byte        onRequestData  count 'control.read ? 0 : onRequestDataLength'   ]
    // It covers the octets behind it as well, so it can't be verified earlier
    [validation 'parity == STATIC_CALL("masterChecksum", sequenceType, STATIC_CALL("xor", control), STATIC_CALL("xor", processData, onRequestData))' "checksum mismatch"]
]

// Answer of the device: on-request data in case of a read access, process data, CKS.
[type IOLinkDeviceMessage(uint 8 onRequestDataLength, uint 8 processDataLength)
    [array    byte        onRequestData  count 'onRequestDataLength'                      ]
    [array    byte        processData    count 'processDataLength'                        ]
    [simple   bit         event                                                           ]
    [simple   bit         processDataInvalid                                              ]
    [implicit uint 6      parity         'STATIC_CALL("deviceChecksum", event, processDataInvalid, STATIC_CALL("xor", onRequestData, processData))']
    [validation 'parity == STATIC_CALL("deviceChecksum", event, processDataInvalid, STATIC_CALL("xor", onRequestData, processData))' "checksum mismatch"]
]

///////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// Direct parameters, page channel
///////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

[enum uint 8 IOLinkMasterCommand
    ['0x5A' FALLBACK                   ]
    ['0x95' MASTER_IDENT               ]
    ['0x96' DEVICE_IDENT               ]
    ['0x97' DEVICE_STARTUP             ]
    ['0x98' PROCESS_DATA_OUTPUT_OPERATE]
    ['0x99' DEVICE_OPERATE             ]
    ['0x9A' DEVICE_PREOPERATE          ]
]

// Page 1, addresses 0x00 to 0x0F
[type IOLinkDirectParameters
    // Write only, see IOLinkMasterCommand
    [simple   uint 8                      masterCommand                                   ]
    [simple   IOLinkCycleTime             masterCycleTime                                 ]
    [simple   IOLinkCycleTime             minCycleTime                                    ]
    [simple   IOLinkMSequenceCapability   mSequenceCapability                             ]
    [simple   IOLinkRevision              revision                                        ]
    [simple   IOLinkProcessDataDescriptor processDataIn                                   ]
    [simple   IOLinkProcessDataDescriptor processDataOut                                  ]
    [simple   uint 16                     vendorId                                        ]
    [simple   uint 24                     deviceId                                        ]
    [simple   uint 16                     functionId                                      ]
    [reserved uint 8                      '0x00'                                          ]
    // Write only, for devices without ISDU
    [simple   uint 8                      systemCommand                                   ]
]

// 0 means that there is no minimum, or that the master does not have a fixed cycle
[type IOLinkCycleTime
    [simple  uint 2  timeBase                                                             ]
    [simple  uint 6  multiplier                                                           ]
    [virtual uint 24 microseconds 'timeBase == 0 ? multiplier * 100 : (timeBase == 1 ? 6400 + multiplier * 400 : 32000 + multiplier * 1600)']
]

[type IOLinkMSequenceCapability
    [reserved uint 2 '0x0'                                                                ]
    [simple   uint 2 preoperateCode                                                       ]
    [simple   uint 3 operateCode                                                          ]
    [simple   bit    isduSupported                                                        ]
]

[type IOLinkRevision
    [simple uint 4 major                                                                  ]
    [simple uint 4 minor                                                                  ]
]

[type IOLinkProcessDataDescriptor
    // The length is a number of octets minus one instead of a number of bits
    [simple   bit    octets                                                               ]
    // Standard IO mode, input only
    [simple   bit    sioSupported                                                         ]
    [reserved uint 1 '0x0'                                                                ]
    [simple   uint 5 length                                                               ]
    [virtual  uint 16 bitCount   'octets ? (length + 1) * 8 : length'                     ]
    [virtual  uint 8  octetCount 'octets ? length + 1 : (length + 7) / 8'                 ]
]

///////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// Acyclic data, ISDU channel
///////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

// Values of the address of MC, everything below is the number of the segment modulo 16.
[enum uint 5 IOLinkFlowControl
    ['0x10' START ]
    ['0x11' IDLE_1]
    ['0x12' IDLE_2]
    ['0x1F' ABORT ]
]

// A single octet 0x00 (no service) or 0x01 (busy) is sent in place of an ISDU as long as there is none.
[enum uint 4 IOLinkService
    ['0x1' WRITE_INDEX           ]
    ['0x2' WRITE_INDEX_SUBINDEX  ]
    ['0x3' WRITE_INDEX16_SUBINDEX]
    ['0x4' WRITE_FAILURE         ]
    ['0x5' WRITE_SUCCESS         ]
    ['0x9' READ_INDEX            ]
    ['0xA' READ_INDEX_SUBINDEX   ]
    ['0xB' READ_INDEX16_SUBINDEX ]
    ['0xC' READ_FAILURE          ]
    ['0xD' READ_SUCCESS          ]
]

[type IOLinkIsdu
    [simple   IOLinkIsduBody body                                                         ]
    // All octets including the checksum result in 0
    [checksum uint 8         crc 'STATIC_CALL("xor", body)'                               ]
]

[discriminatedType IOLinkIsduBody
    [discriminator IOLinkService service                                                  ]
    // Number of all octets including the service and the checksum behind the body, or 1 if it is given by extendedLength
    [implicit uint 4      shortLength    'extendedLength == 0 ? lengthInBytes + 1 : 1'    ]
    [optional uint 8      extendedLength 'shortLength == 1'                               ]
    [validation 'shortLength != 1 || extendedLength >= 17' "extended length used for a short ISDU"]
    // Octets between the lengths and the checksum
    [virtual  int 16      contentLength  'extendedLength == 0 ? shortLength - 2 : extendedLength - 3']
    [typeSwitch service
        ['WRITE_INDEX' *WriteIndex
            [simple uint 8   index                                                        ]
            [array  byte     data count 'contentLength - 1'                               ]
        ]
        ['WRITE_INDEX_SUBINDEX' *WriteIndexSubindex
            [simple uint 8   index                                                        ]
            [simple uint 8   subindex                                                     ]
            [array  byte     data count 'contentLength - 2'                               ]
        ]
        ['WRITE_INDEX16_SUBINDEX' *WriteIndex16Subindex
            [simple uint 16  index                                                        ]
            [simple uint 8   subindex                                                     ]
            [array  byte     data count 'contentLength - 3'                               ]
        ]
        ['WRITE_FAILURE' *WriteFailure
            [simple uint 8   errorCode                                                    ]
            [simple uint 8   additionalCode                                               ]
        ]
        ['WRITE_SUCCESS' *WriteSuccess
        ]
        ['READ_INDEX' *ReadIndex
            [simple uint 8   index                                                        ]
        ]
        ['READ_INDEX_SUBINDEX' *ReadIndexSubindex
            [simple uint 8   index                                                        ]
            [simple uint 8   subindex                                                     ]
        ]
        ['READ_INDEX16_SUBINDEX' *ReadIndex16Subindex
            [simple uint 16  index                                                        ]
            [simple uint 8   subindex                                                     ]
        ]
        ['READ_FAILURE' *ReadFailure
            [simple uint 8   errorCode                                                    ]
            [simple uint 8   additionalCode                                               ]
        ]
        ['READ_SUCCESS' *ReadSuccess
            [array  byte     data count 'contentLength'                                   ]
        ]
    ]
]

///////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// Events, diagnosis channel
///////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

// Address 0x00 of the event memory. Writing it confirms all events.
[type IOLinkStatusCode
    // Type 2, the event memory has an entry for each activated event. Otherwise it is type 1 of legacy devices.
    [simple   bit    details                                                              ]
    // Type 1 only, as the event codes in bits 0 to 4 of activated
    [simple   bit    processDataInvalid                                                   ]
    // Bit n stands for the entry at address 3 * n + 1
    [simple   uint 6 activated                                                            ]
]


[enum uint 2 IOLinkEventType
    ['0x1' NOTIFICATION]
    ['0x2' WARNING     ]
    ['0x3' ERROR       ]
]

[enum uint 2 IOLinkEventMode
    ['0x1' SINGLE_SHOT]
    ['0x2' DISAPPEARS ]
    ['0x3' APPEARS    ]
]

[type IOLinkEvent
    [simple IOLinkEventMode mode                                                          ]
    [simple IOLinkEventType eventType                                                     ]
    // Otherwise the device is the source
    [simple bit             master                                                        ]
    // 0 unknown, 4 application, 5 system
    [simple uint 3          instance                                                      ]
    [simple uint 16         code                                                          ]
]
