/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

// Wireless M-Bus link layer, EN 13757-4.

// Frame without any block CRC. This is what the higher layers work with and what most of radio modules provide.
[type WMBusFrame                                                                             byteOrder='LITTLE_ENDIAN'
    [implicit uint 8          frameLength  'lengthInBytes - 1'                                     ]
    [simple   uint 8          control                                                         ]
    [simple   MBusLinkAddress address                                                         ]
    [simple   MBusUserData('frameLength - 9') userData                                             ]
]

// Frame format A: first block of 10 bytes, then blocks of up to 16 bytes. Each block is followed by its CRC, which is
// not included in the length field.
[type WMBusFrameFormatA                                                                      byteOrder='BIG_ENDIAN'
    [simple   WMBusFirstBlock header                                                          ]
    [virtual  uint 8          numBlocks '(header.frameLength - 9 + 15) / 16'                  ]
    // Size of the entire frame: its content, the length field and a CRC for each block
    [virtual  uint 16         numBytes  'header.frameLength + 1 + 2 * (1 + numBlocks)'        ]
    [array    WMBusBlock('numBytes - curPos > 18 ? 16 : numBytes - curPos - 2') blocks count 'numBlocks']
    [validation 'lengthInBytes == numBytes' "size of the blocks"                              ]
]

[type WMBusFirstBlock                                                                        byteOrder='BIG_ENDIAN'
    [simple   uint 8          frameLength                                                          ]
    [array    byte            data    count '9'                                               ]
    [checksum uint 16         crc     'STATIC_CALL("crc", frameLength, data)'                      ]
]

[type WMBusBlock(uint 8 blockLength)                                                         byteOrder='BIG_ENDIAN'
    [array    byte            data    count 'blockLength'                                     ]
    [checksum uint 16         crc     'STATIC_CALL("crc", data)'                              ]
]

// Frame format B: block 1 and 2 share one CRC and have up to 128 bytes together (including the CRC), the remaining bytes
// are put into block 3. The CRC fields are included in the length field.
[type WMBusFrameFormatB                                                                      byteOrder='BIG_ENDIAN'
    [simple   uint 8          frameLength                                                          ]
    [array    byte            data    count '(frameLength > 127 ? 127 : frameLength) - 2'               ]
    [checksum uint 16         crc     'STATIC_CALL("crc", frameLength, data)'                      ]
    [optional WMBusBlock('frameLength - 129') block3 'frameLength > 129'                                ]
    [validation 'lengthInBytes == frameLength + 1' "size of the blocks"                       ]
]
