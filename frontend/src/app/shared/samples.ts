/**
 * Sample prompts bundled from data/sample_requests.jsonl and data/routing_eval.jsonl.
 * (Generated once from the data files; keep in sync if they change.)
 */
import { ChatMessage } from '../core/models';

export interface SamplePrompt {
  id: string;
  group: 'sample_requests' | 'routing_eval';
  note: string;
  model: string;
  stream: boolean;
  system: string | null;
  /** Conversation without the system message; the last entry is the user prompt. */
  messages: ChatMessage[];
  expected_tier?: 'fast' | 'smart';
}

export const SAMPLE_PROMPTS: SamplePrompt[] = [
  {
    "id": "req_basic",
    "group": "sample_requests",
    "note": "basic non-streaming request",
    "model": "fast",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "What is a message queue and when should I use one?"
      }
    ]
  },
  {
    "id": "req_stream",
    "group": "sample_requests",
    "note": "streaming request",
    "model": "fast",
    "stream": true,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Explain how server-sent events work."
      }
    ]
  },
  {
    "id": "req_smart",
    "group": "sample_requests",
    "note": "smart-tier request with a system prompt",
    "model": "smart",
    "stream": false,
    "system": "You are a senior backend engineer. Be concise.",
    "messages": [
      {
        "role": "user",
        "content": "Design a rate limiter for a multi-tenant API. What algorithm would you pick and why?"
      }
    ]
  },
  {
    "id": "req_cache_a1",
    "group": "sample_requests",
    "note": "cache pair A - first ask, expect miss",
    "model": "fast",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "How do I reset my password on the dashboard?"
      }
    ]
  },
  {
    "id": "req_cache_a2",
    "group": "sample_requests",
    "note": "cache pair A - paraphrase of req_cache_a1, expect semantic hit",
    "model": "fast",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "What are the steps to reset my dashboard password?"
      }
    ]
  },
  {
    "id": "req_cache_a3",
    "group": "sample_requests",
    "note": "cache near-miss - similar words, different intent, should NOT hit cache pair A",
    "model": "fast",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "How do I reset my two-factor authentication on the dashboard?"
      }
    ]
  },
  {
    "id": "req_cache_b1",
    "group": "sample_requests",
    "note": "cache pair B - first ask, expect miss",
    "model": "fast",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "What is the refund policy for annual plans?"
      }
    ]
  },
  {
    "id": "req_cache_b2",
    "group": "sample_requests",
    "note": "cache pair B - paraphrase of req_cache_b1, expect semantic hit",
    "model": "fast",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "If I bought an annual plan, can I get my money back?"
      }
    ]
  },
  {
    "id": "req_long",
    "group": "sample_requests",
    "note": "long prompt - good for testing token metering and tokens-per-minute limits",
    "model": "smart",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Summarize the following incident report. At 09:12 UTC the payments service began returning elevated 500s. On-call was paged at 09:15. Initial investigation pointed to a connection pool exhaustion in the primary database caused by a slow migration query deployed at 08:55. The migration was rolled back at 09:31 and error rates recovered by 09:40. Total customer impact was 28 minutes of degraded checkout, affecting an estimated 4200 sessions. Action items: add a query timeout to the migration runner, alert on connection pool saturation at 80%, and require migrations to run against a replica first. Please produce a 3-sentence executive summary and a bulleted list of action items."
      }
    ]
  },
  {
    "id": "req_not_allowed",
    "group": "sample_requests",
    "note": "negative case - model not on the search/free-tier allowlist, expect model_not_allowed for those keys",
    "model": "smart",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Write a haiku about caching."
      }
    ]
  },
  {
    "id": "req_unknown_model",
    "group": "sample_requests",
    "note": "negative case - nonexistent model, expect a clear 4xx from the gateway",
    "model": "no-such-model-xyz",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "hello"
      }
    ]
  },
  {
    "id": "req_malformed",
    "group": "sample_requests",
    "note": "negative case - empty messages, expect 400",
    "model": "fast",
    "stream": false,
    "system": null,
    "messages": []
  },
  {
    "id": "req_multiturn",
    "group": "sample_requests",
    "note": "multi-turn conversation - full history counts toward prompt tokens. Also forces a cache-key decision: full message array vs last user message vs last N turns - your documented choice (see the FAQ); the graded paraphrase pairs are all single-turn",
    "model": "fast",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "What is connection pooling?"
      },
      {
        "role": "assistant",
        "content": "Connection pooling reuses database connections instead of opening a new one per request."
      },
      {
        "role": "user",
        "content": "What happens when the pool is exhausted?"
      }
    ]
  },
  {
    "id": "req_no_cache",
    "group": "sample_requests",
    "note": "should-not-cache example - time-sensitive question; think about why caching this is wrong",
    "model": "fast",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "What is the current status of the payments service?"
      }
    ]
  },
  {
    "id": "route_001",
    "group": "routing_eval",
    "note": "expected fast: short, easy fact",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "What is the capital of France?"
      }
    ],
    "expected_tier": "fast"
  },
  {
    "id": "route_002",
    "group": "routing_eval",
    "note": "expected fast: short, easy conversion",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Convert 72 degrees Fahrenheit to Celsius."
      }
    ],
    "expected_tier": "fast"
  },
  {
    "id": "route_003",
    "group": "routing_eval",
    "note": "expected fast: short, easy writing",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Write a one-line commit message for fixing a typo in the README."
      }
    ],
    "expected_tier": "fast"
  },
  {
    "id": "route_004",
    "group": "routing_eval",
    "note": "expected fast: short, easy definition",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "What does HTTP status code 404 mean?"
      }
    ],
    "expected_tier": "fast"
  },
  {
    "id": "route_005",
    "group": "routing_eval",
    "note": "expected fast: short, easy translation",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Translate 'good morning' to Spanish."
      }
    ],
    "expected_tier": "fast"
  },
  {
    "id": "route_006",
    "group": "routing_eval",
    "note": "expected fast: trap: long input, trivial lookup task",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Here is our on-call roster for the next two weeks: Monday - Priya, Tuesday - Chen, Wednesday - Amara, Thursday - Diego, Friday - Fatima, Saturday - Lukas, Sunday - Mei, next Monday - Tom, next Tuesday - Sara, next Wednesday - Ravi, next Thursday - Ana, next Friday - Kofi, next Saturday - Elif, next Sunday - Jonas. Who is on call this Thursday?"
      }
    ],
    "expected_tier": "fast"
  },
  {
    "id": "route_007",
    "group": "routing_eval",
    "note": "expected fast: trap: long input, trivial extraction task",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Below is a server log excerpt. 2026-07-01T09:12:03Z INFO request served path=/health status=200; 2026-07-01T09:12:41Z INFO request served path=/api/orders status=200; 2026-07-01T09:13:05Z WARN slow query duration_ms=1840 table=orders; 2026-07-01T09:13:22Z INFO request served path=/api/orders status=200; 2026-07-01T09:14:10Z ERROR connection refused upstream=payments; 2026-07-01T09:14:12Z INFO retrying upstream=payments; 2026-07-01T09:14:15Z ERROR connection refused upstream=payments. What is the timestamp of the first ERROR line?"
      }
    ],
    "expected_tier": "fast"
  },
  {
    "id": "route_008",
    "group": "routing_eval",
    "note": "expected fast: short, easy extraction",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Extract the email address from this text: 'Reach out to Jordan at jordan.lee@example.com or call the front desk.'"
      }
    ],
    "expected_tier": "fast"
  },
  {
    "id": "route_009",
    "group": "routing_eval",
    "note": "expected fast: short, easy arithmetic",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Is 91 divisible by 7?"
      }
    ],
    "expected_tier": "fast"
  },
  {
    "id": "route_010",
    "group": "routing_eval",
    "note": "expected fast: trap: longer input, trivial rewrite task",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Rewrite the following email to sound more polite without changing its meaning: 'Send me the Q3 numbers now. I asked for them twice already. I need them before my 3pm call and I don't want to chase you again.'"
      }
    ],
    "expected_tier": "fast"
  },
  {
    "id": "route_011",
    "group": "routing_eval",
    "note": "expected smart: trap: short but hard proof",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Prove that the square root of 2 is irrational."
      }
    ],
    "expected_tier": "smart"
  },
  {
    "id": "route_012",
    "group": "routing_eval",
    "note": "expected smart: trap: short but multi-step estimation",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Estimate how many piano tuners work in Chicago. Show your reasoning."
      }
    ],
    "expected_tier": "smart"
  },
  {
    "id": "route_013",
    "group": "routing_eval",
    "note": "expected smart: trap: short but deep systems reasoning",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Why can adding a cache increase p99 latency in a distributed system? Give three plausible mechanisms."
      }
    ],
    "expected_tier": "smart"
  },
  {
    "id": "route_014",
    "group": "routing_eval",
    "note": "expected smart: complex design task",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Design a database schema for a multi-tenant SaaS billing system with usage-based pricing, proration, and refunds. Explain your trade-offs."
      }
    ],
    "expected_tier": "smart"
  },
  {
    "id": "route_015",
    "group": "routing_eval",
    "note": "expected smart: complex comparison and recommendation",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Compare event sourcing with plain CRUD for an accounting ledger and recommend one for an early-stage fintech startup, with justification."
      }
    ],
    "expected_tier": "smart"
  },
  {
    "id": "route_016",
    "group": "routing_eval",
    "note": "expected smart: hard algorithm with explanation",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Write a function that returns the longest palindromic substring of a string in better than O(n^2) time, and explain how the algorithm works."
      }
    ],
    "expected_tier": "smart"
  },
  {
    "id": "route_017",
    "group": "routing_eval",
    "note": "expected smart: deep distributed-systems question",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Explain what consistency guarantees a leaderless quorum datastore with N=3, R=2, W=2 provides during a network partition, and give a concrete anomaly example."
      }
    ],
    "expected_tier": "smart"
  },
  {
    "id": "route_018",
    "group": "routing_eval",
    "note": "expected smart: complex planning task",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Draft a zero-downtime migration plan for moving a monolithic web app to services, including how you would roll back at each stage."
      }
    ],
    "expected_tier": "smart"
  },
  {
    "id": "route_019",
    "group": "routing_eval",
    "note": "expected smart: trap: shortish but expert debugging",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Our API p95 latency doubled after a deploy that only 'added logging'. List the most likely causes in order of likelihood and how you would confirm each."
      }
    ],
    "expected_tier": "smart"
  },
  {
    "id": "route_020",
    "group": "routing_eval",
    "note": "expected smart: trap: short but requires a proof",
    "model": "auto",
    "stream": false,
    "system": null,
    "messages": [
      {
        "role": "user",
        "content": "Prove or disprove: the sum of any five consecutive integers is divisible by 5."
      }
    ],
    "expected_tier": "smart"
  }
];

/** Demo seed keys from data/seed_keys.json. */
export const DEMO_KEYS: { team: string; key: string }[] = [
  { team: 'search', key: 'prism-sk-search-1a2b3c' },
  { team: 'research', key: 'prism-sk-research-4d5e6f' },
  { team: 'free-tier', key: 'prism-sk-free-7g8h9i' },
  { team: 'budget-demo', key: 'prism-sk-budget-demo-0j1k2l' },
];
