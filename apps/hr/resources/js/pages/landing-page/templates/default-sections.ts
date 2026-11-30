export const defaultLandingPageSections = {
  sections: [
    {
      key: 'header',
      transparent: false,
      background_color: '#ffffff',
      text_color: '#1f2937',
      button_style: 'gradient'
    },
    {
      key: 'hero',
      title: 'Golden Cement, connected',
      subtitle: 'A connected workplace for Golden Cement teams, shifts, and factory operations.',
      announcement_text: 'A digital workplace built for Golden Cement',
      primary_button_text: 'Get Started',
      secondary_button_text: 'Login',
      image: '',
      background_color: '#f8fafc',
      text_color: '#1f2937',
      layout: 'image-right',
      height: 600,
      stats: [
        { value: 'One', label: 'Connected workplace' },
        { value: 'Every', label: 'Shift in view' },
        { value: 'Secure', label: 'Tenant-ready access' }
      ],
      card: {
        name: 'Golden Cement',
        title: 'Workforce Operations',
        company: 'Plant, office, and field teams',
        initials: 'GC'
      }
    },

    {
      key: 'features',
      title: 'One connected workplace for Golden Cement',
      description: 'Bring workforce records, payroll, shifts, attendance, and operational teams together in one secure platform.',
      background_color: '#ffffff',
      layout: 'grid',
      columns: 3,
      image: '',
      show_icons: true,
      features_list: [
        {
          title: 'Workforce Operations',
          description: 'Keep employee profiles, departments, branches, and role information organized.',
          icon: 'users'
        },
        {
          title: 'Payroll & Benefits',
          description: 'Manage payroll records, allowances, deductions, and employee payslips.',
          icon: 'coins'
        },
        {
          title: 'Shift Attendance',
          description: 'Track shifts, attendance, leave, and workforce availability.',
          icon: 'clock'
        },
        {
          icon: 'user-plus',
          title: 'Factory Teams',
          description: 'Connect factory, office, and field teams through consistent workflows.'
        },

        {
          icon: 'award',
          title: 'Secure Access',
          description: 'Keep company and tenant information separated with role-based access.'
        },

        {
          icon: 'bar-chart-2',
          title: 'Operational Insights',
          description: 'See clear workforce and attendance information for better planning.'
        },
      ]
    },

    {
      key: 'screenshots',
      title: 'A closer look at our industrial world',
      subtitle: 'Factory imagery and a connected digital workplace for the teams behind Golden Cement.'
    },

    {
      key: 'why_choose_us',
      title: 'Designed around Golden Cement',
      subtitle: 'A secure digital workplace for the people, teams, and shifts that keep the company moving.',
      reasons: [
        { title: 'Connected Operations', description: 'Bring workforce, payroll, and attendance workflows into one platform.', icon: 'layers' },
        { title: 'Clear Shift Visibility', description: 'Keep attendance and shift information accessible to authorized teams.', icon: 'clock' },
        {
          icon: 'bar-chart',
          title: 'Useful Insights',
          description: 'Use workforce and attendance reports to support day-to-day planning.'
        },
        {
          icon: 'shield',
          title: 'Tenant-Ready Security',
          description: 'Separate organization data and manage access by role.'
        }
      ],
      stats: [
        { value: 'Golden', label: 'Cement focused', color: 'blue' },
        { value: 'Every', label: 'Team connected', color: 'green' },
        { value: 'Secure', label: 'Access managed', color: 'orange' },

      ]
    },
    // {
    //   key: 'templates',
    //   title: 'Explore Our Templates',
    //   subtitle: 'Choose from our professionally designed templates to create your perfect digital business card.',
    //   background_color: '#f8fafc',
    //   layout: 'grid',
    //   columns: 3,
    //   templates_list: [
    //     { name: 'freelancer', category: 'professional' },
    //     { name: 'doctor', category: 'medical' },
    //     { name: 'restaurant', category: 'food' },
    //     { name: 'realestate', category: 'business' },
    //     { name: 'fitness', category: 'health' },
    //     { name: 'photography', category: 'creative' },
    //     { name: 'lawfirm', category: 'professional' },
    //     { name: 'cafe', category: 'food' },
    //     { name: 'salon', category: 'beauty' },
    //     { name: 'construction', category: 'business' },
    //     { name: 'eventplanner', category: 'services' },
    //     { name: 'tech-startup', category: 'technology' }
    //   ],
    //   cta_text: 'View All Templates',
    //   cta_link: '#'
    // },
    {
      key: 'about',
      title: 'About Golden Cement',
      description: 'A modern digital workplace built to support Golden Cement teams and operations.',
      story_title: 'Connecting the people behind Golden Cement',
      story_content: 'Golden Cement’s day-to-day operations depend on coordinated teams across the plant, office, and field. This workplace brings employee information, payroll, shifts, attendance, and internal services together, helping teams stay informed and giving authorized managers a clearer view of workforce operations.',
      image: 'https://images.unsplash.com/photo-1516937941344-00b4e0337589?auto=format&fit=crop&w=1600&q=85',
      background_color: '#f9fafb',
      layout: 'image-right',
      stats: [
        { value: 'One', label: 'Golden Cement workplace', color: 'blue' },
        { value: 'All', label: 'Teams connected', color: 'green' },
        { value: 'Secure', label: 'Tenant-ready platform', color: 'purple' },
      ]
    },
    {
      key: 'team',
      title: 'Meet Our Team',
      subtitle: 'The people working together to keep Golden Cement moving.',
      cta_title: 'Want to Join Our Team?',
      cta_description: 'Explore opportunities to join Golden Cement’s operations and support teams.',
      cta_button_text: 'View Open Positions',
      members: []
    },
    {
      key: 'testimonials',
      title: 'Built for our teams',
      subtitle: 'A connected experience for Golden Cement employees and administrators.',
      trust_title: 'Golden Cement workforce operations',
      trust_stats: [],
      testimonials: []
    },
    {
      key: 'plans',
      title: 'Golden Cement platform access',
      subtitle: 'Secure access for Golden Cement teams and approved tenant administrators.',
      faq_text: 'Contact the Golden Cement team for access and pricing information.'
    },
    {
      key: 'faq',
      title: 'Frequently Asked Questions',
      subtitle: 'Got questions? We\'ve got answers.',
      cta_text: 'Still have questions?',
      button_text: 'Contact Support',
      faqs: [
        {
          question: 'What is the Golden Cement digital workplace?',
          answer: 'It connects workforce records, shifts, attendance, payroll, and related company workflows in one platform.'
        },
        {
          question: 'Can teams manage attendance and shifts?',
          answer: 'Authorized users can manage shift schedules, attendance records, leave, and related workforce information.'
        },
        {
          question: 'How is access controlled?',
          answer: 'Access is managed through user roles and tenant separation so teams only access information they are permitted to see.'
        },
        {
          question: 'Can I manage recruitment and onboarding?',
          answer: 'Hiring and onboarding workflows can be managed by authorized team members in the platform.'
        },
        {
          question: 'Can access be managed by role?',
          answer: 'Yes. Administrators can assign access according to each user’s responsibilities.'
        },
        {
          question: 'Can teams review workforce information?',
          answer: 'Authorized users can review workforce and attendance information using the available reports.'
        },
        {
          question: 'How can an organization get access?',
          answer: 'Contact the Golden Cement team to discuss access requirements and available options.'
        },

      ]
    },
    {
      key: 'newsletter',
      title: 'Golden Cement updates',
      subtitle: 'Get company and platform updates from Golden Cement.',
      privacy_text: 'No spam, unsubscribe at any time.',
      benefits: [
        {
          icon: '📧',
          title: 'Weekly Updates',
          description: 'Stay informed about Golden Cement workplace updates.'
        },
        {
          icon: '💡',
          title: 'Company News',
          description: 'Get news and announcements from Golden Cement.'
        },
        {
          icon: '📊',
          title: 'Reports & Trends',
          description: 'Receive analytics insights and industry trends directly to your inbox.'
        },
      ]
    },
    {
      key: 'contact',
      title: 'Get in Touch',
      subtitle: 'Have a question about the Golden Cement workplace portal? Contact our team.',
      form_title: 'Send us a Message',
      info_title: 'Contact Information',
      info_description: 'Contact the Golden Cement team for help with the workplace portal.',
      layout: 'split',
      background_color: '#f9fafb'
    },
    {
      key: 'footer',
      description: 'A connected digital workplace for Golden Cement teams and operations.',
      newsletter_title: 'Stay Updated',
      newsletter_subtitle: 'Receive company and platform updates from Golden Cement',
      links: {
        product: [{ name: 'Workforce Features', href: '#features' }, { name: 'Plans', href: '#pricing' }],
        company: [{ name: 'About Golden Cement', href: '#about' }, { name: 'Contact', href: '#contact' }]
      },
      social_links: [
        {
          name: 'Facebook',
          icon: 'Facebook',
          href: '#'
        },
        {
          name: 'Twitter',
          icon: 'Twitter',
          href: '#'
        },
        {
          name: 'LinkedIn',
          icon: 'LinkedIn',
          href: '#'
        },
      ],
      section_titles: {
        product: 'Product',
        company: 'Company'
      }
    }
  ],
  theme: {
    primary_color: '#10b77f',
    secondary_color: '#ffffff',
    accent_color: '#f7f7f7',
    logo_light: '',
    logo_dark: '',
    favicon: ''
  },
  seo: {
    meta_title: 'Golden Cement | Workforce Operations',
    meta_description: 'A connected workplace for Golden Cement teams, shifts, attendance, and workforce operations.',
    meta_keywords: 'Golden Cement, workforce operations, factory, shifts, attendance, payroll, multi-tenant'
  },
  custom_css: '',
  custom_js: '',
  section_order: ['header', 'hero', 'features', 'screenshots', 'why_choose_us', 'about', 'team', 'testimonials', 'plans', 'faq', 'newsletter', 'contact', 'footer'],
  section_visibility: {
    header: true,
    hero: true,
    features: true,
    screenshots: true,
    why_choose_us: true,
    // templates: true,
    about: true,
    team: true,
    testimonials: true,
    plans: true,
    faq: true,
    newsletter: true,
    contact: true,
    footer: true
  }
};